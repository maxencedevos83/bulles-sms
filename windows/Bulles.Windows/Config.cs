using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Win32;

namespace Bulles.Windows;

/// <summary>
/// Réglages du PC, dans %APPDATA%\Bulles\config.json. Le secret partagé avec le téléphone
/// est chiffré par Windows (DPAPI) : il n'est lisible que par votre session Windows.
/// </summary>
public sealed class Config
{
    public string PcId { get; set; } = Guid.NewGuid().ToString("N");
    /** Téléphone associé : identifiant fixe et dernière adresse IP connue sur le Wi-Fi. */
    public string? PhoneId { get; set; }
    public string? PhoneHost { get; set; }
    public int PhonePort { get; set; } = 48650;
    public string? PhoneName { get; set; }
    public string? ProtectedSecret { get; set; }
    public bool Notifications { get; set; } = true;
    public bool NotificationPreview { get; set; } = true;

    public static string Folder => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Bulles");
    private static string FilePath => Path.Combine(Folder, "config.json");

    public bool IsPaired => PhoneHost != null && ProtectedSecret != null;

    public byte[]? Secret
    {
        get
        {
            if (ProtectedSecret == null) return null;
            try
            {
                return ProtectedData.Unprotect(Convert.FromBase64String(ProtectedSecret), Entropy, DataProtectionScope.CurrentUser);
            }
            catch
            {
                return null;
            }
        }
        set => ProtectedSecret = value == null ? null : Convert.ToBase64String(ProtectedData.Protect(value, Entropy, DataProtectionScope.CurrentUser));
    }

    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("bulles-pc-secret");

    public static Config Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                return JsonSerializer.Deserialize<Config>(File.ReadAllText(FilePath)) ?? new Config();
            }
        }
        catch
        {
            // Fichier abîmé : on repart de zéro (il faudra réassocier le téléphone).
        }
        var fresh = new Config();
        fresh.Save();
        return fresh;
    }

    public void Save()
    {
        Directory.CreateDirectory(Folder);
        var tmp = FilePath + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true }));
        File.Move(tmp, FilePath, true);
    }

    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

    /// <summary>Lancement automatique à l'ouverture de session (réduit dans la barre des tâches).</summary>
    public static bool AutoStart
    {
        get
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey);
            return key?.GetValue("Bulles") != null;
        }
        set
        {
            using var key = Registry.CurrentUser.CreateSubKey(RunKey);
            if (value)
            {
                key.SetValue("Bulles", $"\"{Environment.ProcessPath}\" --minimized");
            }
            else
            {
                key.DeleteValue("Bulles", false);
            }
        }
    }
}
