using System.Net;
using System.Net.Sockets;
using System.Text.Json;
using System.Text.Json.Nodes;
using Lex.Core;

var dir = args[0];
using var cert = Wire.NewCertificate();
using var life = new CancellationTokenSource();
var desktop = new FixtureDesktop();
var settings = new Settings { ReceiveDir = Path.Combine(dir, "received"), ShareDir = Path.Combine(dir, "shared"),
    Relay = "localhost:" + args[1], RelaySecret = Environment.GetEnvironmentVariable("LEX_RELAY_SECRET")! };
Directory.CreateDirectory(settings.ShareDir);
var store = new Store(settings, _ => { });
var host = new Host(cert, store, desktop);
int Listen(Route route)
{
    var address = route == Route.Local ? IPAddress.Parse(Environment.GetEnvironmentVariable("LEX_TEST_LAN") ?? "127.0.0.1") : IPAddress.Loopback;
    var listener = new TcpListener(address, 0);
    var serving = Network.Listen(host, listener, route, life.Token);
    if (serving.IsFaulted) serving.GetAwaiter().GetResult();
    return ((IPEndPoint)listener.LocalEndpoint).Port;
}
int lan = Listen(Route.Local), direct = Listen(Route.Direct);
store.Change(s => s with { Direct = $"localhost:{direct}" });
var discovery = Network.Discover(host.Pin, life.Token);
if (discovery.IsFaulted) await discovery;
for (int i = 0; i < 6; i++) _ = Network.RelayWorker(host, store, msg => Console.Error.WriteLine(msg), life.Token);
void Reply(object r) => Console.WriteLine(JsonSerializer.Serialize(r, Wire.Json));
Reply(new { op = "ready", lan, direct, pin = host.Pin });
while (Console.ReadLine() is { } line)
{
    var m = JsonNode.Parse(line)!.AsObject();
    switch (m.Str("op"))
    {
        case "pairing": host.Pairing(true); break;
        case "approve": desktop.Decision?.TrySetResult(m.Flag("allow")); break;
        case "grant": host.SetAccess(store.Snapshot.Peers.Single().Key, (Access)m.Int("permissions"), m.Flag("internet")); break;
        case "drop":
            string key = store.Snapshot.Peers.Single().Key;
            string path = Path.Combine(dir, "shared", "offer.txt");
            try
            {
                int offered = host.OfferFiles(m.Flag("changed") ? "previous-phone" : key, [path, path]);
                Reply(new { offered });
            }
            catch (InvalidOperationException ex) { Reply(new { offered = 0, reason = ex.Message }); }
            continue;
        case "disconnect": host.Disconnect(); break;
        case "pauseScreen": host.ScreenPaused = m.Flag("paused"); break;
        case "changePicture": desktop.Revision++; break;
        case "pauseFiles": host.PauseTransfers(); break;
        case "revoke": host.Revoke(store.Snapshot.Peers.Single().Key); break;
        case "exit": life.Cancel(); return;
        case "stats": break;
        default: throw new InvalidDataException("Invalid fixture operation");
    }
    Reply(new { code = desktop.Code, peers = store.Snapshot.Peers.Length, active = host.ActiveKey != null,
        x = desktop.X, y = desktop.Y, heldKey = desktop.HeldKey, heldButton = desktop.HeldButton,
        button = desktop.Button, captures = desktop.Captures, text = desktop.Text, released = desktop.Released, clicks = desktop.Clicks });
}

sealed class FixtureDesktop : IDesktop
{
    public volatile TaskCompletionSource<bool>? Decision;
    public volatile string Code = "", Text = "", Clip = "";
    public volatile int X, Y, Released, Clicks, Revision, Captures;
    public volatile string Button = "";
    public volatile bool HeldKey, HeldButton;
    public Task<bool> ConfirmPair(string name, string code, CancellationToken ct)
    {
        Decision = new(TaskCreationOptions.RunContinuationsAsynchronously); Code = code;
        return Decision.Task.WaitAsync(ct);
    }
    public void Input(JsonObject m)
    {
        switch (m.Str("op"))
        {
            case "move": X += m.Int("x"); Y += m.Int("y"); break;
            case "text": Text = m.Str("text"); break;
            case "button": HeldButton = m.Flag("down"); break;
            case "key": HeldKey = m.Flag("down"); break;
            case "point": Button = m.Str("button", "left"); Clicks++; break;
            default: throw new InvalidDataException("Unexpected fixture input");
        }
    }
    public void Release() { HeldKey = false; HeldButton = false; Released++; }
    public Task<string> Clipboard(bool read, string value, CancellationToken ct)
    { if (!read) Clip = value; return Task.FromResult(read ? Clip : ""); }
    public string[] Monitors() => ["Fixture left", "Fixture right"];
    public ScreenCapture Capture(int monitor, PictureQuality quality)
    {
        Captures++;
        byte[] jpeg = [0xff, 0xd8, (byte)monitor, (byte)(quality.Edge == 640 ? 1 : 0), 0xff, 0xd9];
        if (quality.Edge == 960)
        {
            Array.Resize(ref jpeg, 128 * 1024);
            jpeg[7] = (byte)Revision;
        }
        return new(jpeg, new(2500 + Captures, 5000));
    }
    public void Status(string message) { }
    public void Progress(string name, long bytes, long total) { }
}
