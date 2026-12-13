using System.Net.Security;
using System.Security.Authentication;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json.Nodes;

namespace Lex.Core;

public sealed partial class Host(X509Certificate2 certificate, Store store, IDesktop desktop)
{
    private sealed record Session(string Key, Route Route, string Id, CancellationTokenSource Life)
    {
        public FolderIndex Index { get; } = new();
        public PhoneStatus Phone { get; set; } = new(Id, null, false, false, false);
        public long RingUntil { get; set; }
    }
    private readonly object gate = new();
    private Session? current;
    private sealed record Recovery(string Key, string Id, Route Route, long Until);
    private Recovery? recovery;
    public bool Recoverable { get { lock (gate) return recovery?.Until > Environment.TickCount64; } }
    private DateTime pairingUntil;
    private readonly SemaphoreSlim pairPrompt = new(1);
    private readonly SemaphoreSlim fileLanes = new(5), screenLanes = new(1), mediaLanes = new(1);
    private readonly HashSet<CancellationTokenSource> transfers = [];
    private readonly FileExchange files = new(store, desktop);
    public string Pin { get; } = Wire.Pin(certificate);
    public string? ActiveKey { get { lock (gate) return current?.Key; } }
    public PhoneStatus? Phone { get { lock (gate) return current?.Phone; } }
    public event Action? PhoneChanged;

    // Bind a click to the displayed session. A new connection always needs a new request.
    public bool RingPhone(string sessionId, bool ring)
    {
        lock (gate)
        {
            if (current is not { Route: Route.Local } s || s.Id != sessionId || !s.Phone.CanRing) return false;
            if (s.Phone.Ringing == ring) return true;
            s.RingUntil = ring ? Environment.TickCount64 + 15000 : 0;
            s.Phone = s.Phone with { Ringing = ring };
        }
        PhoneChanged?.Invoke();
        return true;
    }

    private void UpdatePhone(Session session, JsonObject ping)
    {
        lock (gate)
        {
            if (current != session) return;
            int? battery = (int?)ping["battery"];
            if (battery is < 0 or > 100) battery = null;
            bool allowed = session.Route == Route.Local && ping.Flag("canRing");
            if (!allowed) session.RingUntil = 0;
            var info = new PhoneStatus(session.Id, battery, battery.HasValue && ping.Flag("charging"),
                allowed, session.RingUntil > Environment.TickCount64);
            if (info == session.Phone) return;
            session.Phone = info;
        }
        PhoneChanged?.Invoke();
    }
    // The local owner can pause all screen capture for this run, independently of the phone's permissions.
    public volatile bool ScreenPaused;
    private volatile int viewing = -1;
    public string Connection
    {
        get
        {
            lock (gate)
            {
                if (current is not { } s) return "Disconnected";
                var screen = ScreenPaused ? " · Screen paused" : viewing < 0 ? "" : $" · Sharing monitor {viewing + 1}";
                return $"{Find(s.Key)?.Name} · {s.Route}{screen}";
            }
        }
    }

    public void Pairing(bool open) { lock (gate) pairingUntil = open ? DateTime.UtcNow.AddMinutes(2) : DateTime.MinValue; }
    private bool PairingOpen { get { lock (gate) return DateTime.UtcNow < pairingUntil; } }
    private Peer? Find(string key) => store.Snapshot.Peers.FirstOrDefault(p => p.Key == key);

    public void SetAccess(string key, Access access, bool internet)
    {
        lock (gate)
        {
            if (recovery?.Key == key) recovery = null;
            var old = Find(key) ?? throw new InvalidOperationException("Unknown phone");
            store.Change(s => s with { Peers = s.Peers.Select(p => p.Key == key ? p with { Access = access, Internet = internet } : p).ToArray() });
            if (current?.Key == key && ((old.Access & ~access) != 0 || (current.Route != Route.Local && !internet)))
                End(current);
        }
    }

    // A file picker or confirmation dialog can stay open across a session change.
    // Check the confirmed identity and its grant at the point we publish the offers.
    public int OfferFiles(string key, IEnumerable<string> paths)
    {
        var selected = paths.Where(File.Exists).Select(Path.GetFullPath).ToHashSet(StringComparer.OrdinalIgnoreCase);
        if (selected.Count == 0) return 0;
        lock (gate)
        {
            if (current != null && current.Key != key)
                throw new InvalidOperationException("Recipient changed. Review the phone in Files and try again.");
            if (Find(key)?.Access.HasFlag(Access.Files) != true)
                throw new InvalidOperationException("File access changed. Review permissions in Devices.");
            store.Change(s => s with {
                Offers = s.Offers.Where(o => o.Key != key || !selected.Contains(o.Path))
                    .Concat(selected.Select(path => new Offer(key, path))).ToArray()
            });
        }
        return selected.Count;
    }

    public void Revoke(string key)
    {
        lock (gate)
        {
            if (recovery?.Key == key) recovery = null;
            store.Change(s => s with { Peers = s.Peers.Where(p => p.Key != key).ToArray(), Offers = s.Offers.Where(o => o.Key != key).ToArray() });
            if (current?.Key == key) End(current);
        }
    }

    public void Disconnect()
    {
        lock (gate)
        {
            recovery = null;
            if (current is not null) End(current);
            else desktop.Status("Disconnected");
        }
    }
    private async Task Expire(Recovery lease)
    {
        await Task.Delay(TimeSpan.FromSeconds(45));
        lock (gate)
        {
            if (recovery != lease) return;
            recovery = null;
            desktop.Status("Reconnection window closed");
        }
    }
    public void PauseTransfers() { lock (gate) foreach (var transfer in transfers) transfer.Cancel(); }

    private void End(Session session, bool interrupted = false)
    {
        lock (gate)
        {
            if (current != session) return;
            if (interrupted)
            {
                recovery = new(session.Key, session.Id, session.Route, Environment.TickCount64 + 45000);
                _ = Expire(recovery);
            }
            session.Life.Cancel();
            try { desktop.Release(); }
            finally { current = null; desktop.Status("Disconnected"); }
        }
    }

    private Peer Require(Session session, Access access)
    {
        lock (gate)
        {
            var p = Find(session.Key);
            if (session != current || p is null || (session.Route != Route.Local && !p.Internet) || (p.Access & access) != access)
                throw new UnauthorizedAccessException("Permission denied by the PC");
            return p;
        }
    }

    private object Profile(Session session)
    {
        var p = Require(session, Access.None);
        var cfg = store.Snapshot;
        var offers = p.Access.HasFlag(Access.Files) ? cfg.Offers.Where(o => o.Key == p.Key).Take(64)
            .Select(o => new { id = Wire.Hash(Path.GetFullPath(o.Path)), name = Path.GetFileName(o.Path), o.Delivery }).ToArray() : [];
        return new { op = "status", session = session.Id, pc = Environment.MachineName, route = session.Route.ToString(),
            phoneV1 = true, ring = session.Phone.Ringing, mediaV1 = desktop is IMediaDesktop,
            listV2 = true, resumeV1 = true, screenV2 = true, videoV1 = desktop is IVideoDesktop, presenter = true, permissions = (int)p.Access, direct = p.Internet ? cfg.Direct : "", relay = p.Internet ? cfg.Relay : "",
            ticket = p.Internet && cfg.Relay.Length > 0 ? cfg.RelayRoute : "", offers };
    }

    public async Task Serve(Stream transport, Route route, CancellationToken stopping)
    {
        using var tls = new SslStream(transport);
        using var setup = CancellationTokenSource.CreateLinkedTokenSource(stopping);
        setup.CancelAfter(TimeSpan.FromSeconds(10));
        Session? owned = null;
        bool interrupted = false;
        try
        {
            await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions {
                ServerCertificate = certificate, EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13
            }, setup.Token);
            var nonce = Wire.Token();
            await tls.Send(new { op = "hello", v = 1, nonce, pc = Environment.MachineName }, setup.Token);
            var req = await tls.Read(setup.Token);
            Wire.Verify(req, Pin, nonce);
            var key = req.Str("key");
            if (req.Str("op") == "pair")
            {
                if (route != Route.Local || !PairingOpen || !await pairPrompt.WaitAsync(0, setup.Token))
                    throw new UnauthorizedAccessException("Open Pair a phone on the PC");
                try
                {
                    setup.CancelAfter(TimeSpan.FromSeconds(90));
                    var name = req.Str("name").Trim();
                    if (name.Length is < 1 or > 80 || name.Any(char.IsControl)) throw new InvalidDataException("Invalid phone name");
                    var code = Wire.Code(Pin, nonce, key);
                    await tls.Send(new { op = "compare" }, setup.Token);
                    var pcApproval = desktop.ConfirmPair(name, code, setup.Token);
                    var phone = await tls.Read(setup.Token);
                    if (phone.Str("op") != "confirm" || !phone.Flag("allow") || !await pcApproval.WaitAsync(setup.Token))
                        throw new UnauthorizedAccessException("Pairing declined");
                    lock (gate)
                    {
                        if (!PairingOpen) throw new UnauthorizedAccessException("Pairing window closed");
                        if (Find(key) is null) store.Change(s => s with { Peers = [.. s.Peers, new(key, name, Access.Input, false)] });
                        Pairing(false);
                    }
                    await tls.Send(new { op = "paired" }, setup.Token);
                    desktop.Status($"Paired {name}");
                }
                finally { setup.Cancel(); pairPrompt.Release(); }
                return;
            }
            if (req.Str("op") != "open") throw new InvalidDataException("Unknown handshake");
            string lane = req.Str("lane");
            Session session;
            lock (gate)
            {
                var p = Find(key);
                if (p is null || (route != Route.Local && !p.Internet)) throw new UnauthorizedAccessException("This phone is not authorized");
                if (lane is "control" or "resume")
                {
                    if (lane == "resume")
                    {
                        // The proof covers the old session ID. A new nonce and a new ID prevent replay.
                        bool Matches(string phone, string id, Route previous) => phone == key && id == req.Str("session")
                            && (previous == Route.Local) == (route == Route.Local);
                        if (current is { } active && Matches(active.Key, active.Id, active.Route))
                            End(active); // A half-open TCP socket can outlive the network that carried it.
                        else if (recovery is not { } lost || lost.Until <= Environment.TickCount64 ||
                            !Matches(lost.Key, lost.Id, lost.Route))
                            throw new UnauthorizedAccessException("Session ended on the PC. Connect again manually.");
                    }
                    if (current is not null) throw new IOException("PC already has an active session");
                    recovery = null;
                    current = owned = new(key, route, Wire.Token(), CancellationTokenSource.CreateLinkedTokenSource(stopping));
                    desktop.Status($"Connected to {p.Name} via {route}");
                }
                session = current ?? throw new UnauthorizedAccessException("Control session ended");
                if (session.Key != key || session.Route != route || (owned is null && req.Str("session") != session.Id))
                    throw new UnauthorizedAccessException("Invalid session");
            }
            var ct = session.Life.Token;
            using var close = ct.Register(transport.Dispose);
            if (owned is not null)
            {
                await tls.Send(Profile(session), ct);
                try { await Control(tls, session, ct); }
                catch (Exception e) when (!ct.IsCancellationRequested && e is IOException or OperationCanceledException)
                {
                    interrupted = true;
                    throw;
                }
                return;
            }
            var (grant, slots) = lane switch {
                "files" => (Access.Files, fileLanes),
                "screen" => (Access.Screen, screenLanes),
                "media" when desktop is IMediaDesktop => (Access.Media, mediaLanes),
                _ => throw new InvalidDataException("Invalid channel")
            };
            Require(session, grant);
            if (!await slots.WaitAsync(lane == "files" ? 0 : 1200, ct)) throw new IOException("Channel busy");
            try
            {
                await tls.Send(new { op = "ok" }, ct);
                if (lane == "files")
                {
                    using var transfer = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    using var interrupt = transfer.Token.Register(transport.Dispose);
                    lock (gate) transfers.Add(transfer);
                    try { await files.Run(tls, key, session.Index, transfer.Token); }
                    finally { lock (gate) transfers.Remove(transfer); }
                }
                else if (lane == "media") await Media(tls, session, (IMediaDesktop)desktop, ct);
                else
                {
                    try { await Screen(tls, session, ct); }
                    finally { SetViewing(-1); }
                }
            }
            finally { slots.Release(); }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            if (!interrupted && tls.IsAuthenticated && !stopping.IsCancellationRequested)
            {
                using var deadline = new CancellationTokenSource(800);
                try { await tls.Send(new { op = "error", message = ex is UnauthorizedAccessException or InvalidDataException or IOException ? ex.Message : "Connection ended" }, deadline.Token); }
                catch (Exception) { }
            }
        }
        finally { if (owned is not null) { End(owned, interrupted); owned.Life.Dispose(); } }
    }

    private async Task Control(Stream s, Session session, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            using var idle = CancellationTokenSource.CreateLinkedTokenSource(ct);
            idle.CancelAfter(TimeSpan.FromSeconds(9));
            var m = await s.Read(idle.Token);
            switch (m.Str("op"))
            {
                case "ping":
                    UpdatePhone(session, m);
                    await s.Send(Profile(session), idle.Token);
                    break;
                case "bye": return;
                case "clipGet": case "clipSet":
                    Require(session, Access.Clipboard);
                    var value = m.Str("text");
                    if (value.Length > 16000) throw new InvalidDataException("Clipboard limit is 16000 characters");
                    string result = await desktop.Clipboard(m.Str("op") == "clipGet", value, idle.Token);
                    if (result.Length > 16000) throw new InvalidDataException("Clipboard limit is 16000 characters");
                    await s.Send(new { op = "clipboard", text = result }, idle.Token);
                    break;
                default:
                    lock (gate)
                    {
                        Require(session, m.Str("op") == "point" ? Access.Input | Access.Screen : Access.Input);
                        desktop.Input(m);
                    }
                    await s.Send(new { op = "ok" }, idle.Token);
                    break;
            }
        }
    }

    // A slow or unresponsive player must never stall the pointer or the heartbeat.
    private async Task Media(Stream stream, Session session, IMediaDesktop player, CancellationToken ct)
    {
        Playback? track = null;
        while (!ct.IsCancellationRequested)
        {
            using var deadline = CancellationTokenSource.CreateLinkedTokenSource(ct);
            deadline.CancelAfter(TimeSpan.FromSeconds(10));
            var token = deadline.Token;
            var m = await stream.Read(token);
            var peer = Require(session, Access.Media);
            switch (m.Str("op"))
            {
                case "nowPlaying":
                    track = await player.NowPlaying(token);
                    await stream.Send(new { op = "media", track }, token);
                    break;
                case "seek":
                    var position = m.Number("positionMs");
                    bool applied = peer.Access.HasFlag(Access.Input) && track is { CanSeek: true }
                        && m.Str("id") == track.Id && m["positionMs"] != null && position >= 0 && position <= track.DurationMs
                        && await player.Seek(track.Id, position, token);
                    await stream.Send(new { op = "seek", applied }, token);
                    break;
                default: throw new InvalidDataException("Unknown media request");
            }
            await Task.Delay(150, ct);
        }
    }

    private void SetViewing(int monitor)
    {
        if (viewing == monitor) return;
        viewing = monitor;
        desktop.Status(monitor < 0 ? "Screen sharing stopped" : $"Sharing monitor {monitor + 1}");
    }

    private async Task Screen(Stream s, Session session, CancellationToken ct)
    {
        // Reuse is scoped to one authenticated screen stream. A new stream always starts with a full picture.
        byte[]? previous = null;
        var identity = (Index: -1, Name: "", Edge: 0);
        int repeats = 0;
        while (!ct.IsCancellationRequested)
        {
            var m = await s.Read(ct);
            Require(session, Access.Screen);
            if (m.Str("op") == "video")
            {
                await StreamVideo(s, session, m, ct);
                return;
            }
            if (m.Str("op") != "frame") throw new InvalidDataException("Expected frame request");
            var monitors = desktop.Monitors();
            if (monitors.Length == 0) throw new IOException("No monitors available");
            int monitor = Math.Clamp(m.Int("monitor"), 0, monitors.Length - 1);
            bool low = m.Flag("low");
            var quality = PictureQuality.Select(low, m.Int("edge"));
            var next = (monitor, monitors[monitor], quality.Edge);
            var picture = ScreenPaused ? null : desktop.Capture(monitor, quality);
            if (picture is null || ScreenPaused)
            {
                previous = null;
                repeats = 0;
                SetViewing(-1);
                if (!m.Flag("screenV2")) throw new IOException("Screen sharing paused on the PC");
                await s.Send(new { op = "paused" }, ct);
                await Task.Delay(500, ct);
                continue;
            }
            SetViewing(monitor);
            bool same = m.Flag("reuse") && identity == next && previous is not null &&
                picture.Jpeg.AsSpan().SequenceEqual(previous);
            await s.Send(new { op = "frame", monitor, monitors, quality.Edge, picture.Pointer, same }, ct);
            if (!same)
            {
                await Wire.WriteFrame(s, picture.Jpeg, ct);
                previous = picture.Jpeg;
                identity = next;
            }
            repeats = same ? Math.Min(4, repeats + 1) : 0;
            await Task.Delay(low ? 750 : repeats >= 4 ? 220 : 90, ct);
        }
    }
}
