using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace Bulles.Windows;

/// <summary>
/// Même protocole que l'app Android (app/src/main/java/app/bulles/sms/pc/PcProtocol.kt) :
/// trames préfixées par leur longueur, JSON en clair pendant l'authentification, puis
/// AES-256-GCM avec une clé de session dérivée du secret partagé.
/// </summary>
public sealed class Framer
{
    private const int MaxFrame = 24 * 1024 * 1024;
    private readonly Stream _stream;
    private readonly SemaphoreSlim _writeLock = new(1, 1);
    private AesGcm? _aes;
    private long _sendCounter;
    private long _receiveCounter;
    private const byte SendDir = 1;    // PC → téléphone
    private const byte ReceiveDir = 2; // téléphone → PC

    public Framer(Stream stream) => _stream = stream;

    public void StartEncryption(byte[] sessionKey) => _aes = new AesGcm(sessionKey, 16);

    private static byte[] Nonce(byte dir, long counter)
    {
        var nonce = new byte[12];
        nonce[0] = dir;
        BinaryPrimitives.WriteInt64BigEndian(nonce.AsSpan(4), counter);
        return nonce;
    }

    private async Task ReadExactly(byte[] buffer, CancellationToken token)
    {
        var read = 0;
        while (read < buffer.Length)
        {
            var n = await _stream.ReadAsync(buffer.AsMemory(read), token);
            if (n == 0) throw new IOException("Connexion fermée");
            read += n;
        }
    }

    public async Task<JsonObject> ReadAsync(CancellationToken token)
    {
        var header = new byte[4];
        await ReadExactly(header, token);
        var length = BinaryPrimitives.ReadInt32BigEndian(header);
        if (length < 0 || length > MaxFrame) throw new IOException("Trame invalide");
        var data = new byte[length];
        await ReadExactly(data, token);
        if (_aes != null) data = Decrypt(data);
        return JsonNode.Parse(Encoding.UTF8.GetString(data)) as JsonObject ?? throw new IOException("JSON invalide");
    }

    private byte[] Decrypt(byte[] data)
    {
        if (data.Length < 28) throw new IOException("Trame trop courte");
        var nonce = data.AsSpan(0, 12);
        if (!CryptographicOperations.FixedTimeEquals(nonce, Nonce(ReceiveDir, _receiveCounter))) throw new IOException("Trame rejouée");
        _receiveCounter++;
        var cipherLength = data.Length - 12 - 16;
        var plain = new byte[cipherLength];
        _aes!.Decrypt(nonce, data.AsSpan(12, cipherLength), data.AsSpan(12 + cipherLength, 16), plain);
        return plain;
    }

    private byte[] Encrypt(byte[] data)
    {
        var nonce = Nonce(SendDir, _sendCounter++);
        var frame = new byte[12 + data.Length + 16];
        nonce.CopyTo(frame, 0);
        _aes!.Encrypt(nonce, data, frame.AsSpan(12, data.Length), frame.AsSpan(12 + data.Length, 16));
        return frame;
    }

    public async Task WriteAsync(JsonObject json, CancellationToken token)
    {
        await _writeLock.WaitAsync(token);
        try
        {
            var data = Encoding.UTF8.GetBytes(json.ToJsonString());
            if (_aes != null) data = Encrypt(data);
            var header = new byte[4];
            BinaryPrimitives.WriteInt32BigEndian(header, data.Length);
            await _stream.WriteAsync(header, token);
            await _stream.WriteAsync(data, token);
            await _stream.FlushAsync(token);
        }
        finally
        {
            _writeLock.Release();
        }
    }
}

public static class Crypto
{
    public static byte[] Hmac(byte[] key, params byte[][] parts)
    {
        using var hmac = new HMACSHA256(key);
        var all = parts.SelectMany(p => p).ToArray();
        return hmac.ComputeHash(all);
    }

    public static byte[] Utf8(string s) => Encoding.UTF8.GetBytes(s);
}

/// <summary>Téléphone trouvé sur le Wi-Fi.</summary>
public sealed record FoundPhone(string Id, string Name, string Host, int Port);

/// <summary>Liaison Wi-Fi locale avec le téléphone : découverte, reconnexion automatique, requêtes et événements.</summary>
public sealed class PhoneLink
{
    public const int DiscoveryPort = 48651;
    private const string DiscoveryRequest = "BULLES_DISCOVER_1";
    private const int Version = 2;

    private readonly Config _config;
    private readonly ConcurrentDictionary<long, TaskCompletionSource<JsonObject>> _pending = new();
    private long _nextId;
    private Framer? _framer;
    private TcpClient? _client;
    private CancellationTokenSource? _loop;
    private readonly SemaphoreSlim _wake = new(0);

    /// <summary>état : "unpaired", "connecting", "connected", "offline".</summary>
    public event Action<string, string?>? StateChanged;
    public event Action<JsonObject>? EventReceived;

    public string State { get; private set; } = "offline";
    public string? Detail { get; private set; }

    public PhoneLink(Config config) => _config = config;

    private void SetState(string state, string? detail = null)
    {
        State = state;
        Detail = detail;
        StateChanged?.Invoke(state, detail);
    }

    /// <summary>Cherche les téléphones Bulles sur le réseau local (diffusion UDP).</summary>
    public static async Task<List<FoundPhone>> DiscoverAsync(TimeSpan duration)
    {
        var found = new Dictionary<string, FoundPhone>();
        using var udp = new UdpClient(new IPEndPoint(IPAddress.Any, 0)) { EnableBroadcast = true };
        var request = Encoding.UTF8.GetBytes(DiscoveryRequest);
        var targets = new HashSet<IPAddress> { IPAddress.Broadcast };
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up || nic.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
            foreach (var u in nic.GetIPProperties().UnicastAddresses)
            {
                if (u.Address.AddressFamily != AddressFamily.InterNetwork || u.IPv4Mask == null) continue;
                var ip = u.Address.GetAddressBytes();
                var mask = u.IPv4Mask.GetAddressBytes();
                var broadcast = new byte[4];
                for (var i = 0; i < 4; i++) broadcast[i] = (byte)(ip[i] | ~mask[i]);
                targets.Add(new IPAddress(broadcast));
            }
        }
        var end = DateTime.UtcNow + duration;
        var nextSend = DateTime.MinValue;
        while (DateTime.UtcNow < end)
        {
            if (DateTime.UtcNow >= nextSend)
            {
                foreach (var t in targets)
                {
                    try { await udp.SendAsync(request, request.Length, new IPEndPoint(t, DiscoveryPort)); } catch { }
                }
                nextSend = DateTime.UtcNow.AddMilliseconds(700);
            }
            using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(250));
            try
            {
                var result = await udp.ReceiveAsync(cts.Token);
                if (JsonNode.Parse(Encoding.UTF8.GetString(result.Buffer)) is JsonObject o && o["id"] != null)
                {
                    var id = (string)o["id"]!;
                    found[id] = new FoundPhone(id, (string?)o["name"] ?? "Téléphone", result.RemoteEndPoint.Address.ToString(), (int?)o["port"] ?? 48650);
                }
            }
            catch (OperationCanceledException) { }
            catch (SocketException) { }
            catch (System.Text.Json.JsonException) { }
        }
        return found.Values.OrderBy(p => p.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
    }

    public void Start()
    {
        _loop?.Cancel();
        _loop = new CancellationTokenSource();
        var token = _loop.Token;
        Task.Run(() => RunAsync(token));
    }

    public void Stop()
    {
        _loop?.Cancel();
        Disconnect();
    }

    /// <summary>Réessaie tout de suite (au lieu d'attendre le prochain essai).</summary>
    public void RetryNow() => _wake.Release();

    private void Disconnect()
    {
        try { _client?.Close(); } catch { }
        _client = null;
        _framer = null;
        foreach (var p in _pending.Values) p.TrySetException(new IOException("Téléphone déconnecté"));
        _pending.Clear();
    }

    private static async Task<(TcpClient, Framer)> ConnectAsync(string host, int port, CancellationToken token)
    {
        var client = new TcpClient { NoDelay = true };
        try
        {
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
            timeout.CancelAfter(TimeSpan.FromSeconds(6));
            try
            {
                await client.ConnectAsync(host, port, timeout.Token);
            }
            catch (OperationCanceledException) when (!token.IsCancellationRequested)
            {
                throw new IOException("Le téléphone ne répond pas");
            }
            return (client, new Framer(client.GetStream()));
        }
        catch
        {
            try { client.Close(); } catch { }
            throw;
        }
    }

    private async Task RunAsync(CancellationToken token)
    {
        var delay = 3;
        while (!token.IsCancellationRequested)
        {
            if (!_config.IsPaired)
            {
                SetState("unpaired");
                await WaitAsync(TimeSpan.FromSeconds(5), token);
                continue;
            }
            try
            {
                SetState("connecting");
                TcpClient client;
                Framer framer;
                try
                {
                    (client, framer) = await ConnectAsync(_config.PhoneHost!, _config.PhonePort, token);
                }
                catch (Exception) when (!token.IsCancellationRequested && _config.PhoneId != null)
                {
                    // L'adresse IP du téléphone a peut-être changé : on le cherche sur le Wi-Fi.
                    var phone = (await DiscoverAsync(TimeSpan.FromSeconds(2))).FirstOrDefault(p => p.Id == _config.PhoneId)
                        ?? throw new IOException("Téléphone introuvable sur le Wi-Fi.");
                    _config.PhoneHost = phone.Host;
                    _config.PhonePort = phone.Port;
                    _config.Save();
                    (client, framer) = await ConnectAsync(phone.Host, phone.Port, token);
                }
                _client = client;
                await AuthenticateAsync(framer, token);
                _framer = framer;
                delay = 3;
                SetState("connected", _config.PhoneName);
                using var pinger = CancellationTokenSource.CreateLinkedTokenSource(token);
                _ = Task.Run(() => PingLoop(pinger.Token));
                await ReadLoop(framer, token);
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested)
            {
                break;
            }
            catch (UnpairedException)
            {
                _config.Secret = null;
                _config.Save();
                Disconnect();
                SetState("unpaired", "Le téléphone ne reconnaît plus ce PC. Associez-le à nouveau.");
                continue;
            }
            catch (Exception e)
            {
                SetState("offline", Friendly(e));
            }
            Disconnect();
            await WaitAsync(TimeSpan.FromSeconds(delay), token);
            delay = Math.Min(delay * 2, 30);
        }
    }

    private static string Friendly(Exception e) => e switch
    {
        SocketException => "Impossible de joindre le téléphone. Vérifiez qu'il est sur le même Wi-Fi et que « Bulles sur PC » est activé.",
        IOException io => io.Message.Contains("Téléphone") || io.Message.Contains("téléphone") ? io.Message : "Liaison coupée.",
        _ => e.Message,
    };

    private async Task WaitAsync(TimeSpan time, CancellationToken token)
    {
        try { await _wake.WaitAsync(time, token); } catch (OperationCanceledException) { }
    }

    private sealed class UnpairedException : Exception { }

    private async Task AuthenticateAsync(Framer framer, CancellationToken token)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(20));
        token = timeout.Token;
        var secret = _config.Secret ?? throw new UnpairedException();
        var nonceC = RandomNumberGenerator.GetBytes(16);
        await framer.WriteAsync(new JsonObject { ["op"] = "hello", ["v"] = Version, ["pc"] = _config.PcId, ["nonce"] = Convert.ToBase64String(nonceC) }, token);
        var hello = await framer.ReadAsync(token);
        if (hello["ok"]?.GetValue<bool>() != true)
        {
            if ((string?)hello["error"] == "unpaired") throw new UnpairedException();
            throw new IOException((string?)hello["error"] ?? "Refusé par le téléphone");
        }
        var nonceS = Convert.FromBase64String((string)hello["nonce"]!);
        var mac = Crypto.Hmac(secret, Crypto.Utf8("bulles-pc"), nonceC, nonceS);
        await framer.WriteAsync(new JsonObject { ["op"] = "proof", ["mac"] = Convert.ToBase64String(mac) }, token);
        var answer = await framer.ReadAsync(token);
        if (answer["ok"]?.GetValue<bool>() != true) throw new UnpairedException();
        var expected = Crypto.Hmac(secret, Crypto.Utf8("bulles-phone"), nonceC, nonceS);
        var given = Convert.FromBase64String((string?)answer["mac"] ?? "");
        if (!CryptographicOperations.FixedTimeEquals(expected, given)) throw new IOException("Le téléphone n'a pas prouvé son identité");
        framer.StartEncryption(Crypto.Hmac(secret, Crypto.Utf8("bulles-key"), nonceC, nonceS));
    }

    private async Task ReadLoop(Framer framer, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            var msg = await framer.ReadAsync(token);
            if (msg.ContainsKey("re"))
            {
                var id = msg["re"]!.GetValue<long>();
                if (_pending.TryRemove(id, out var tcs)) tcs.TrySetResult(msg);
            }
            else if (msg.ContainsKey("event"))
            {
                EventReceived?.Invoke(msg);
            }
        }
    }

    private async Task PingLoop(CancellationToken token)
    {
        while (!token.IsCancellationRequested && State == "connected")
        {
            await Task.Delay(TimeSpan.FromSeconds(25), token);
            try
            {
                await RequestAsync(new JsonObject { ["op"] = "ping" }, TimeSpan.FromSeconds(20));
            }
            catch (OperationCanceledException) { break; }
            catch
            {
                // Pas de réponse : on coupe pour relancer la connexion.
                try { _client?.Close(); } catch { }
                break;
            }
        }
    }

    /// <summary>Envoie une requête au téléphone et attend sa réponse ({ok, data} ou {ok:false, error}).</summary>
    public async Task<JsonObject> RequestAsync(JsonObject request, TimeSpan? timeout = null)
    {
        var framer = _framer ?? throw new IOException("Téléphone non connecté");
        var id = Interlocked.Increment(ref _nextId);
        request["id"] = id;
        var tcs = new TaskCompletionSource<JsonObject>(TaskCreationOptions.RunContinuationsAsynchronously);
        _pending[id] = tcs;
        try
        {
            await framer.WriteAsync(request, CancellationToken.None);
            var finished = await Task.WhenAny(tcs.Task, Task.Delay(timeout ?? TimeSpan.FromSeconds(60)));
            if (finished != tcs.Task) throw new TimeoutException("Le téléphone ne répond pas");
            return await tcs.Task;
        }
        finally
        {
            _pending.TryRemove(id, out _);
        }
    }

    /// <summary>
    /// Association : échange de clés ECDH, puis le même code à 6 chiffres s'affiche sur le PC
    /// ([onCode]) et sur le téléphone, où vous l'acceptez. Renvoie null si c'est réussi, sinon l'erreur.
    /// </summary>
    public async Task<string?> PairAsync(string host, int port, Action<string> onCode)
    {
        Stop();
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(150));
            var (client, framer) = await ConnectAsync(host, port, cts.Token);
            using (client)
            {
                using var ecdh = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
                var pcPublic = ecdh.ExportSubjectPublicKeyInfo();
                await framer.WriteAsync(new JsonObject
                {
                    ["op"] = "pair",
                    ["v"] = Version,
                    ["pc"] = _config.PcId,
                    ["name"] = Environment.MachineName,
                    ["key"] = Convert.ToBase64String(pcPublic),
                }, cts.Token);
                var first = await framer.ReadAsync(cts.Token);
                if (first["ok"]?.GetValue<bool>() != true) return (string?)first["error"] ?? "Association refusée";
                var phonePublic = Convert.FromBase64String((string)first["key"]!);
                using var other = ECDiffieHellman.Create();
                other.ImportSubjectPublicKeyInfo(phonePublic, out _);
                var shared = ecdh.DeriveKeyFromHash(other.PublicKey, HashAlgorithmName.SHA256);
                var secret = Crypto.Hmac(shared, Crypto.Utf8("bulles-secret"), pcPublic, phonePublic);
                var sas = Crypto.Hmac(shared, Crypto.Utf8("bulles-code"), pcPublic, phonePublic);
                var number = ((uint)sas[0] << 24 | (uint)sas[1] << 16 | (uint)sas[2] << 8 | sas[3]) % 1_000_000;
                onCode(number.ToString("D6"));

                var answer = await framer.ReadAsync(cts.Token);
                if (answer["ok"]?.GetValue<bool>() != true) return (string?)answer["error"] ?? "Association refusée";
                _config.PhoneHost = host;
                _config.PhonePort = port;
                _config.PhoneId = (string?)first["id"];
                _config.PhoneName = (string?)first["phone"] ?? "Téléphone";
                _config.Secret = secret;
                _config.Save();
            }
            return null;
        }
        catch (OperationCanceledException)
        {
            return "Temps écoulé : acceptez l'association sur le téléphone dans les 2 minutes.";
        }
        catch (SocketException)
        {
            return "Impossible de joindre le téléphone. Il doit être sur le même Wi-Fi, avec « Bulles sur PC » activé.";
        }
        catch (Exception e)
        {
            return e.Message;
        }
        finally
        {
            Start();
        }
    }

    public void Forget()
    {
        Stop();
        _config.PhoneHost = null;
        _config.PhoneId = null;
        _config.PhoneName = null;
        _config.Secret = null;
        _config.Save();
        Start();
    }
}
