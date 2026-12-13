using System.Security.Cryptography;
using Microsoft.Win32.SafeHandles;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Lex.Core;

public record SharedFile(string Id, string Name, long Size, bool Push);

public sealed class FileExchange(Store store, IDesktop desktop)
{
    private static readonly Regex DeviceName = new(@"^(CON|PRN|AUX|NUL|CONIN\$|CONOUT\$|(COM|LPT)[0-9¹²³])(\.|$)",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private readonly SemaphoreSlim uploading = new(1);

    public static string CheckName(string name)
    {
        if (name.Length is 0 or > 200 || name is "." or ".." || name.StartsWith(".lex-", StringComparison.OrdinalIgnoreCase)
            || name.EndsWith(' ') || name.EndsWith('.') || name.IndexOfAny("<>:\"/\\|?*".ToCharArray()) >= 0
            || name.Any(char.IsControl) || DeviceName.IsMatch(name))
            throw new InvalidDataException("Invalid file name");
        return name;
    }

    private static void NoLink(string path)
    {
        // GetAttributes also finds a dangling symbolic link.
        try
        {
            if ((File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
                throw new InvalidDataException("Linked files and directories cannot be shared");
        }
        catch (FileNotFoundException) { }
        catch (DirectoryNotFoundException) { }
    }

    private static IEnumerable<(FileInfo file, bool push)> Paths(Settings settings, string key)
    {
        foreach (var o in settings.Offers.Where(o => o.Key == key)) yield return (new FileInfo(o.Path), true);
        if (settings.ShareDir.Length == 0 || !Directory.Exists(settings.ShareDir)) yield break;
        NoLink(settings.ShareDir);
        foreach (var file in new DirectoryInfo(settings.ShareDir).EnumerateFiles()) yield return (file, false);
    }

    private static IEnumerable<(SharedFile item, string path)> Items(Settings settings, string key)
    {
        HashSet<string> seen = new(StringComparer.OrdinalIgnoreCase);
        foreach (var (f, push) in Paths(settings, key))
        {
            var path = f.FullName;
            if (!seen.Add(path) || !f.Exists || (f.Attributes & FileAttributes.ReparsePoint) != 0
                || f.Name.StartsWith(".lex-", StringComparison.OrdinalIgnoreCase)) continue;
            yield return (new(Wire.Hash(path), f.Name, f.Length, push), path);
        }
    }

    internal async Task Run(Stream stream, string key, FolderIndex index, CancellationToken ct)
    {
        var m = await stream.Read(ct);
        switch (m.Str("op"))
        {
            case "browse":
                var settings = store.Snapshot;
                var result = index.Browse(settings, Items(settings, key).Select(x => x.item), m.Flag("refresh"), m.Str("query"),
                    m.Str("order", "Name"), m.Int("start"), ct);
                await stream.Send(result, ct);
                break;
            case "list":
                int start = Math.Max(0, m.Int("start"));
                var page = Items(store.Snapshot, key).Skip(start).Take(49).Select(x => x.item).ToArray();
                await stream.Send(new { op = "list", items = page.Take(48), next = page.Length == 49 ? start + 48 : -1 }, ct);
                break;
            case "get":
                await Download(stream, key, index, m, ct);
                break;
            case "received":
                string delivery = m.Str("delivery");
                store.Change(s => s with { Offers = s.Offers.Where(o => o.Key != key || o.Delivery != delivery).ToArray() });
                await stream.Send(new { op = "ok" }, ct);
                break;
            case "put":
                if (!await uploading.WaitAsync(0, ct)) throw new IOException("Another upload is finishing. Retry shortly.");
                try { await Upload(stream, key, m, ct); }
                finally { uploading.Release(); }
                break;
            default: throw new InvalidDataException("Unknown file request");
        }
    }

    private string ResolveDownload(string key, FolderIndex index, string id, CancellationToken ct)
    {
        var name = index.NameFor(id);
        var settings = store.Snapshot;
        if (name != null && settings.ShareDir.Length != 0)
        {
            // Only a leaf name read from this PC can be a hint. Rebuild the path inside the
            // currently shared directory and recheck the ID, directory and file on every get.
            string path = Path.GetFullPath(Path.Combine(settings.ShareDir, name));
            if (Wire.Hash(path) == id)
            {
                NoLink(settings.ShareDir);
                return path;
            }
        }
        // Individual offers, resumed downloads and legacy clients need no browse request.
        foreach (var row in Items(settings, key))
        {
            ct.ThrowIfCancellationRequested();
            if (row.item.Id == id) return row.path;
        }
        throw new FileNotFoundException("File is no longer shared");
    }

    private async Task Download(Stream s, string key, FolderIndex index, JsonObject m, CancellationToken ct)
    {
        var path = ResolveDownload(key, index, m.Str("id"), ct);
        NoLink(path);
        if (!File.Exists(path)) throw new FileNotFoundException("File is no longer shared");
        var name = Path.GetFileName(path);
        using var src = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, Wire.Chunk, true);
        var sha = Convert.ToHexStringLower(await SHA256.HashDataAsync(src, ct));
        long offset = m.Str("sha") == sha ? m.Number("offset") : 0;
        if (offset < 0 || offset > src.Length) offset = 0;
        src.Position = offset;
        await s.Send(new { op = "data", name, size = src.Length, sha, offset }, ct);
        var buffer = new byte[Wire.Chunk];
        int n;
        while ((n = await src.ReadAsync(buffer, ct)) != 0)
        {
            await Wire.WriteFrame(s, buffer.AsMemory(0, n), ct);
            desktop.Progress(name, src.Position, src.Length);
        }
    }

    private async Task Upload(Stream s, string key, JsonObject m, CancellationToken ct)
    {
        var name = CheckName(m.Str("name"));
        var sha = m.Str("sha");
        var size = m.Number("size");
        if (size < 0 || sha.Length != 64 || !sha.All(char.IsAsciiHexDigit)) throw new InvalidDataException("Invalid file metadata");
        var root = store.Snapshot.ReceiveDir;
        if (string.IsNullOrWhiteSpace(root)) throw new InvalidDataException("Choose a receive folder on the PC");
        Directory.CreateDirectory(root);
        NoLink(root);
        string dest = Path.Combine(root, name), work = Path.Combine(root, ".lex-partials");
        NoLink(dest);
        if (File.Exists(dest))
        {
            if (new FileInfo(dest).Length == size)
            {
                using var existing = File.OpenRead(dest);
                if (Convert.ToHexStringLower(await SHA256.HashDataAsync(existing, ct)) == sha)
                {
                    await s.Send(new { op = "done", sha }, ct);
                    return;
                }
            }
            if (!m.Flag("overwrite"))
            {
                await s.Send(new { op = "conflict" }, ct);
                return;
            }
        }
        Directory.CreateDirectory(work);
        NoLink(work);
        var part = Path.Combine(work, Wire.Hash($"{key}\n{name}\n{size}\n{sha}") + ".part");
        NoLink(part);
        using (var dst = new FileStream(part, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None, 1, true))
        {
            if (dst.Length > size) dst.SetLength(0);
            dst.Position = dst.Length;
            await s.Send(new { op = "ready", offset = dst.Position }, ct);
            var header = new byte[sizeof(int)];
            var buffer = new byte[Wire.Chunk];
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            using var verifyStop = CancellationTokenSource.CreateLinkedTokenSource(ct);
            var verifyBuffer = new byte[Wire.Chunk];
            var handle = dst.SafeFileHandle;
            long scheduled = dst.Position;
            Task readback = HashRange(handle, hash, verifyBuffer, 0, scheduled, verifyStop.Token);
            try
            {
                while (dst.Position < size)
                {
                    int limit = (int)Math.Min(Wire.Chunk, size - dst.Position);
                    int count = await Wire.ReadFileChunk(s, header, buffer.AsMemory(0, limit), ct);
                    await dst.WriteAsync(buffer.AsMemory(0, count), ct);
                    desktop.Progress(name, dst.Position, size);
                    // Verify completed extents from the file while the next bytes arrive.
                    // Only one reader owns the SHA-256 state, independent of the writer's offset.
                    if (readback.IsCompleted && dst.Position - scheduled >= 8 * 1024 * 1024)
                    {
                        await readback;
                        readback = HashRange(handle, hash, verifyBuffer, scheduled, dst.Position, verifyStop.Token);
                        scheduled = dst.Position;
                    }
                }
                await readback;
                await HashRange(handle, hash, verifyBuffer, scheduled, size, ct);
            }
            finally
            {
                verifyStop.Cancel();
                try { await readback; } catch (OperationCanceledException) when (verifyStop.IsCancellationRequested) { }
            }
            if (Convert.ToHexStringLower(hash.GetHashAndReset()) != sha)
            {
                dst.SetLength(0);
                throw new InvalidDataException("SHA-256 mismatch");
            }
            dst.Flush(true);
        }
        ct.ThrowIfCancellationRequested();
        NoLink(dest);
        File.Move(part, dest, m.Flag("overwrite"));
        await s.Send(new { op = "done", sha }, ct);
        desktop.Status($"Received {name}");
    }

    private static async Task HashRange(SafeFileHandle handle, IncrementalHash hash, byte[] buffer,
        long from, long end, CancellationToken ct)
    {
        while (from < end)
        {
            int limit = (int)Math.Min(buffer.Length, end - from);
            int read = await RandomAccess.ReadAsync(handle, buffer.AsMemory(0, limit), from, ct);
            if (read == 0) throw new EndOfStreamException("Partial file shortened during verification");
            hash.AppendData(buffer, 0, read);
            from += read;
        }
    }
}
