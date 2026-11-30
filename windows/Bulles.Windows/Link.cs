using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using InTheHand.Net;
using InTheHand.Net.Sockets;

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

/// <summary>Liaison Bluetooth avec le téléphone : reconnexion automatique, requêtes et événements.</summary>
public sealed class PhoneLink
{
    public static readonly Guid ServiceUuid = new("6b1e5a3c-2f4d-4b8e-9c71-b0b1e5000001");
    private const int Version = 1;

    private readonly Config _config;
    private readonly ConcurrentDictionary<long, TaskCompletionSource<JsonObject>> _pending = new();
    private long _nextId;
    private Framer? _framer;
    private BluetoothClient? _client;
    private CancellationTokenSource? _loop;
    private readonly SemaphoreSlim _wake = new(0);

    /// <summary>état : "unpaired", "connecting", "connected", "offline", "nobluetooth".</summary>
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

    public static List<(string Name, ulong Address)> PairedDevices()
    {
        using var client = new BluetoothClient();
        return client.PairedDevices
            .Select(d => (d.DeviceName, d.DeviceAddress.ToUInt64()))
            .OrderBy(d => d.DeviceName, StringComparer.CurrentCultureIgnoreCase)
            .ToList();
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

    private static async Task<(BluetoothClient, Framer)> ConnectAsync(ulong address, CancellationToken token)
    {
        var client = new BluetoothClient();
        try
        {
            var connect = Task.Run(() => client.Connect(new BluetoothAddress(address), ServiceUuid), token);
            var finished = await Task.WhenAny(connect, Task.Delay(TimeSpan.FromSeconds(20), token));
            if (finished != connect) throw new IOException("Le téléphone ne répond pas");
            await connect;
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
                var (client, framer) = await ConnectAsync(_config.PhoneAddress, token);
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
            catch (PlatformNotSupportedException)
            {
                SetState("nobluetooth", "Ce PC n'a pas de Bluetooth, ou il est désactivé.");
            }
            catch (Exception e) when (e is SocketException || e is IOException || e is InvalidOperationException || e is CryptographicException)
            {
                SetState("offline", Friendly(e));
            }
            catch (Exception e)
            {
                SetState("offline", e.Message);
            }
            Disconnect();
            await WaitAsync(TimeSpan.FromSeconds(delay), token);
            delay = Math.Min(delay * 2, 30);
        }
    }

    private static string Friendly(Exception e) => e switch
    {
        SocketException s when s.SocketErrorCode == SocketError.TimedOut || s.SocketErrorCode == SocketError.HostDown =>
            "Téléphone hors de portée ou Bluetooth éteint.",
        SocketException =>
            "Impossible de joindre le téléphone. Vérifiez que « Bulles sur PC » est activé dans les réglages de Bulles.",
        _ => e.Message,
    };

    private async Task WaitAsync(TimeSpan time, CancellationToken token)
    {
        try { await _wake.WaitAsync(time, token); } catch (OperationCanceledException) { }
    }

    private sealed class UnpairedException : Exception { }

    private async Task AuthenticateAsync(Framer framer, CancellationToken token)
    {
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

    /// <summary>Association avec le code à 6 chiffres affiché sur le téléphone.</summary>
    public async Task<string?> PairAsync(ulong address, string deviceName, string code)
    {
        Stop();
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(40));
            var (client, framer) = await ConnectAsync(address, cts.Token);
            using (client)
            {
                await framer.WriteAsync(new JsonObject
                {
                    ["op"] = "pair",
                    ["v"] = Version,
                    ["pc"] = _config.PcId,
                    ["name"] = Environment.MachineName,
                    ["code"] = code.Replace(" ", ""),
                }, cts.Token);
                var answer = await framer.ReadAsync(cts.Token);
                if (answer["ok"]?.GetValue<bool>() != true) return (string?)answer["error"] ?? "Association refusée";
                _config.PhoneAddress = address;
                _config.PhoneName = (string?)answer["phone"] ?? deviceName;
                _config.Secret = Convert.FromBase64String((string)answer["secret"]!);
                _config.Save();
            }
            return null;
        }
        catch (SocketException)
        {
            return "Impossible de joindre ce téléphone. Activez « Bulles sur PC » dans les réglages de Bulles sur le téléphone.";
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
        _config.PhoneAddress = 0;
        _config.PhoneName = null;
        _config.Secret = null;
        _config.Save();
        Start();
    }
}
