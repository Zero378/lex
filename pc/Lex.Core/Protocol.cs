using System.Buffers.Binary;
using System.Net.Security;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Lex.Core;

public static class Wire
{
    public const int LanPort = 47831, DirectPort = 47832, DiscoveryPort = 47830;
    public const int Chunk = 256 * 1024, MaxFrame = 2 * 1024 * 1024;
    public static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);

    public static async Task<byte[]> ReadFrame(Stream stream, int limit, CancellationToken ct)
    {
        byte[] header = new byte[4];
        await stream.ReadExactlyAsync(header, ct);
        int size = BinaryPrimitives.ReadInt32BigEndian(header);
        if (size < 1 || size > limit) throw new InvalidDataException("Invalid frame size");
        byte[] bytes = new byte[size];
        await stream.ReadExactlyAsync(bytes, ct);
        return bytes;
    }

    public static async ValueTask<int> ReadFileChunk(Stream stream, byte[] header, Memory<byte> buffer, CancellationToken ct)
    {
        await stream.ReadExactlyAsync(header, ct);
        int size = BinaryPrimitives.ReadInt32BigEndian(header);
        if (size < 1 || size > buffer.Length) throw new InvalidDataException("Invalid file chunk size");
        await stream.ReadExactlyAsync(buffer[..size], ct);
        return size;
    }

    public static async Task WriteFrame(Stream stream, ReadOnlyMemory<byte> bytes, CancellationToken ct)
    {
        if (bytes.Length < 1 || bytes.Length > MaxFrame) throw new InvalidDataException("Invalid frame size");
        byte[] header = new byte[4];
        BinaryPrimitives.WriteInt32BigEndian(header, bytes.Length);
        await stream.WriteAsync(header, ct);
        await stream.WriteAsync(bytes, ct);
    }

    public static async Task Send(this Stream s, object message, CancellationToken ct)
    {
        byte[] payload = JsonSerializer.SerializeToUtf8Bytes(message, Json);
        if (payload.Length > MaxFrame) throw new InvalidDataException("Invalid frame size");
        byte[] frame = new byte[sizeof(int) + payload.Length];
        BinaryPrimitives.WriteInt32BigEndian(frame, payload.Length);
        payload.CopyTo(frame, sizeof(int));
        await s.WriteAsync(frame, ct);
    }

    public static async Task<JsonObject> Read(this Stream s, CancellationToken ct) =>
        JsonNode.Parse(await ReadFrame(s, 128 * 1024, ct))?.AsObject()
        ?? throw new InvalidDataException("Missing message");

    public static string Str(this JsonObject m, string key, string fallback = "") => (string?)m[key] ?? fallback;
    public static int Int(this JsonObject m, string key) => (int?)m[key] ?? 0;
    public static long Number(this JsonObject m, string key) => (long?)m[key] ?? 0;
    public static bool Flag(this JsonObject m, string key) => (bool?)m[key] ?? false;
    public static string Hash(string value) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(value)));
    public static string Token() => Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(32));
    public static string Pin(X509Certificate2 certificate) => certificate.GetCertHashString(HashAlgorithmName.SHA256).ToLowerInvariant();
    public static string Code(string pin, string nonce, string key)
    {
        string digits = Hash($"lex-pair-v1\n{pin}\n{nonce}\n{key}")[..12].ToUpperInvariant();
        return $"{digits[..4]} {digits[4..8]} {digits[8..]}";
    }

    public static void Verify(JsonObject request, string pin, string nonce)
    {
        byte[] raw = Convert.FromBase64String(request.Str("key"));
        using var key = ECDsa.Create();
        key.ImportSubjectPublicKeyInfo(raw, out int consumed);
        if (consumed != raw.Length || key.ExportParameters(false).Curve.Oid.Value != "1.2.840.10045.3.1.7")
            throw new InvalidDataException("Expected P-256 key");
        var challenge = string.Join('\n', "lex-v1", pin, nonce, request.Str("op"), request.Str("lane"), request.Str("session"));
        if (!key.VerifyData(Encoding.UTF8.GetBytes(challenge), Convert.FromBase64String(request.Str("proof")),
                HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence))
            throw new UnauthorizedAccessException("Phone identity rejected");
    }

    public static X509Certificate2 NewCertificate()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var req = new CertificateRequest("CN=Lex Desktop", key, HashAlgorithmName.SHA256);
        req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        using var cert = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(10));
        return X509CertificateLoader.LoadPkcs12(cert.Export(X509ContentType.Pfx), null, X509KeyStorageFlags.Exportable);
    }
}
