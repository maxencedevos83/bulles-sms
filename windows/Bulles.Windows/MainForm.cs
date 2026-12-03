using System.Diagnostics;
using System.Reflection;
using System.Text.Json.Nodes;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace Bulles.Windows;

/// <summary>
/// Fenêtre principale : l'interface (HTML) est affichée par WebView2, la liaison Wi-Fi
/// et les notifications sont gérées ici. Fermer la fenêtre la range dans la zone de notification.
/// </summary>
public sealed class MainForm : Form
{
    private readonly Config _config = Config.Load();
    private readonly PhoneLink _link;
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill };
    private readonly NotifyIcon _tray;
    private readonly EventWaitHandle _showSignal = new(false, EventResetMode.AutoReset, @"Local\BullesPourWindowsShow");
    private bool _allowVisible;
    private bool _webReady;
    private bool _quitting;
    private bool _toldAboutTray;
    private string? _activeKey;
    private string? _lastNotifiedKey;

    public MainForm(bool startMinimized)
    {
        _allowVisible = !startMinimized;
        Text = "Bulles";
        Icon = LoadIcon();
        StartPosition = FormStartPosition.CenterScreen;
        Size = new Size(1120, 760);
        MinimumSize = new Size(720, 480);
        BackColor = Color.White;
        Controls.Add(_web);

        var menu = new ContextMenuStrip();
        menu.Items.Add("Ouvrir Bulles", null, (_, _) => ShowWindow());
        menu.Items.Add("Quitter", null, (_, _) => Quit());
        _tray = new NotifyIcon { Icon = Icon, Text = "Bulles", Visible = true, ContextMenuStrip = menu };
        _tray.DoubleClick += (_, _) => ShowWindow();
        _tray.BalloonTipClicked += (_, _) =>
        {
            ShowWindow();
            if (_lastNotifiedKey != null) Post(new JsonObject { ["type"] = "open", ["key"] = _lastNotifiedKey });
        };

        _link = new PhoneLink(_config);
        _link.StateChanged += (state, detail) => OnUi(() =>
        {
            _tray.Text = state == "connected" ? $"Bulles · relié à {_config.PhoneName}" : "Bulles · téléphone non relié";
            PostState();
        });
        _link.EventReceived += e => OnUi(() => OnPhoneEvent(e));
        _link.Start();

        // Second lancement de Bulles : on montre cette fenêtre.
        var watcher = new Thread(() =>
        {
            while (true)
            {
                _showSignal.WaitOne();
                OnUi(ShowWindow);
            }
        }) { IsBackground = true };
        watcher.Start();
    }

    private static Icon LoadIcon()
    {
        using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("app.ico");
        return stream != null ? new Icon(stream) : SystemIcons.Application;
    }

    protected override void SetVisibleCore(bool value)
    {
        if (!_allowVisible)
        {
            value = false;
            if (!IsHandleCreated) CreateHandle();
        }
        base.SetVisibleCore(value);
    }

    protected override async void OnShown(EventArgs e)
    {
        base.OnShown(e);
        await InitWebAsync();
    }

    private async Task InitWebAsync()
    {
        if (_web.CoreWebView2 != null) return;
        try
        {
            var folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Bulles", "WebView2");
            var env = await CoreWebView2Environment.CreateAsync(null, folder);
            await _web.EnsureCoreWebView2Async(env);
        }
        catch (WebView2RuntimeNotFoundException)
        {
            var open = MessageBox.Show(
                "Bulles a besoin du composant Microsoft Edge WebView2, absent de ce PC.\n\nOuvrir la page de téléchargement ?",
                "Bulles", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
            if (open == DialogResult.Yes) OpenExternal("https://go.microsoft.com/fwlink/p/?LinkId=2124703");
            return;
        }

        var core = _web.CoreWebView2!;
        core.Settings.AreDevToolsEnabled = false;
        core.Settings.IsStatusBarEnabled = false;
        core.Settings.AreBrowserAcceleratorKeysEnabled = false;
        core.Settings.IsZoomControlEnabled = true;
        core.WebMessageReceived += (_, args) => OnWebMessage(args.WebMessageAsJson);
        core.NewWindowRequested += (_, args) =>
        {
            args.Handled = true;
            OpenExternal(args.Uri);
        };
        core.NavigationStarting += (_, args) =>
        {
            // Seule la page de Bulles s'affiche ici ; les liens s'ouvrent dans le navigateur.
            if (_webReady && !args.Uri.StartsWith("data:") && !args.Uri.StartsWith("about:"))
            {
                args.Cancel = true;
                OpenExternal(args.Uri);
            }
        };
        using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("index.html")!;
        using var reader = new StreamReader(stream);
        core.NavigateToString(await reader.ReadToEndAsync());
    }

    private static void OpenExternal(string url)
    {
        if (!url.StartsWith("http://") && !url.StartsWith("https://") && url != "ms-settings:network") return;
        try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); } catch { }
    }

    private void OnUi(Action action)
    {
        if (IsDisposed) return;
        try
        {
            if (InvokeRequired) BeginInvoke(action); else action();
        }
        catch (InvalidOperationException) { }
    }

    private void Post(JsonObject json)
    {
        if (!_webReady || _web.CoreWebView2 == null) return;
        _web.CoreWebView2.PostWebMessageAsJson(json.ToJsonString());
    }

    private void PostState() => Post(new JsonObject
    {
        ["type"] = "state",
        ["state"] = _link.State,
        ["detail"] = _link.Detail,
        ["phone"] = _config.PhoneName,
    });

    private JsonObject SettingsJson() => new()
    {
        ["autostart"] = Config.AutoStart,
        ["notifications"] = _config.Notifications,
        ["preview"] = _config.NotificationPreview,
        ["phone"] = _config.PhoneName,
        ["pc"] = Environment.MachineName,
        ["version"] = Application.ProductVersion.Split('+')[0],
    };

    private void Reply(JsonNode? id, bool ok, JsonNode? data = null, string? error = null) => Post(new JsonObject
    {
        ["type"] = "res",
        ["id"] = id?.DeepClone(),
        ["ok"] = ok,
        ["data"] = data,
        ["error"] = error,
    });

    private async void OnWebMessage(string raw)
    {
        if (JsonNode.Parse(raw) is not JsonObject msg) return;
        var id = msg["id"];
        try
        {
            switch ((string?)msg["type"])
            {
                case "ready":
                    _webReady = true;
                    PostState();
                    Reply(id, true, SettingsJson());
                    break;
                case "req":
                    var request = msg["req"]!.AsObject();
                    msg.Remove("req");
                    var answer = await _link.RequestAsync(request);
                    var ok = answer["ok"]?.GetValue<bool>() == true;
                    var data = answer["data"];
                    answer.Remove("data");
                    Reply(id, ok, data, (string?)answer["error"]);
                    break;
                case "devices":
                    var phones = await PhoneLink.DiscoverAsync(TimeSpan.FromSeconds(2.5));
                    var list = new JsonArray();
                    foreach (var p in phones) list.Add(new JsonObject { ["name"] = p.Name, ["host"] = p.Host, ["port"] = p.Port, ["id"] = p.Id });
                    Reply(id, true, list);
                    break;
                case "pair":
                    var host = ((string?)msg["host"] ?? "").Trim();
                    var port = (int?)msg["port"] ?? 48650;
                    var error = await _link.PairAsync(host, port, code => OnUi(() => Post(new JsonObject { ["type"] = "pairCode", ["code"] = code })));
                    Reply(id, error == null, null, error);
                    break;
                case "forget":
                    _link.Forget();
                    Reply(id, true, SettingsJson());
                    break;
                case "retry":
                    _link.RetryNow();
                    Reply(id, true);
                    break;
                case "settings":
                    Reply(id, true, SettingsJson());
                    break;
                case "setSetting":
                    var value = msg["value"]?.GetValue<bool>() == true;
                    switch ((string?)msg["key"])
                    {
                        case "autostart": Config.AutoStart = value; break;
                        case "notifications": _config.Notifications = value; break;
                        case "preview": _config.NotificationPreview = value; break;
                    }
                    _config.Save();
                    Reply(id, true, SettingsJson());
                    break;
                case "active":
                    _activeKey = (string?)msg["key"];
                    break;
                case "unread":
                    var count = msg["count"]?.GetValue<int>() ?? 0;
                    Text = count > 0 ? $"Bulles ({count})" : "Bulles";
                    break;
                case "openUrl":
                    OpenExternal((string?)msg["url"] ?? "");
                    break;
            }
        }
        catch (Exception e)
        {
            Reply(id, false, null, e is TimeoutException ? "le téléphone ne répond pas" : e is IOException ? "téléphone non relié" : e.Message);
        }
    }

    private void OnPhoneEvent(JsonObject e)
    {
        Post(new JsonObject { ["type"] = "event", ["event"] = e.DeepClone() });
        if ((string?)e["event"] != "incoming" || !_config.Notifications) return;
        if (e["silent"]?.GetValue<bool>() == true) return;
        var key = (string?)e["key"];
        // Conversation déjà ouverte devant vous : pas de notification.
        if (Visible && WindowState != FormWindowState.Minimized && ContainsFocus && key == _activeKey) return;
        var message = e["message"] as JsonObject;
        var body = (string?)message?["body"];
        if (string.IsNullOrWhiteSpace(body))
        {
            var mime = (string?)message?["attachments"]?.AsArray().FirstOrDefault()?["mime"] ?? "";
            body = mime.StartsWith("image/") ? "Photo" : mime.StartsWith("video/") ? "Vidéo" : mime.StartsWith("audio/") ? "Message vocal" : "Pièce jointe";
        }
        var sender = (string?)message?["senderName"];
        if (sender != null) body = $"{sender} : {body}";
        _lastNotifiedKey = key;
        var title = (string?)e["name"] ?? "Nouveau message";
        _tray.ShowBalloonTip(6000, _config.NotificationPreview ? title : "Bulles",
            _config.NotificationPreview ? Truncate(body, 200) : "Nouveau message", ToolTipIcon.None);
    }

    private static string Truncate(string s, int max) => s.Length <= max ? s : s[..max] + "…";

    private void ShowWindow()
    {
        _allowVisible = true;
        Show();
        if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
        Activate();
        BringToFront();
    }

    private void Quit()
    {
        _quitting = true;
        Close();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_quitting && e.CloseReason == CloseReason.UserClosing)
        {
            // La croix range Bulles près de l'horloge pour continuer à recevoir les messages.
            e.Cancel = true;
            Hide();
            if (!_toldAboutTray)
            {
                _toldAboutTray = true;
                _tray.ShowBalloonTip(4000, "Bulles reste ouvert", "Vous recevrez vos messages ici. Clic droit sur l'icône pour quitter.", ToolTipIcon.None);
                _lastNotifiedKey = null;
            }
            return;
        }
        _link.Stop();
        _tray.Visible = false;
        _tray.Dispose();
        base.OnFormClosing(e);
    }
}
