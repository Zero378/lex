using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace Lex.Core;

public static class Network
{
    private static IEnumerable<UnicastIPAddressInformation> Addresses() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
        .SelectMany(n => n.GetIPProperties().UnicastAddresses);

    public static string[] LocalAddresses() => Addresses().Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork)
        .Select(a => a.Address.ToString()).Distinct().ToArray();

    public static bool OnLink(IPAddress address)
    {
        if (address.IsIPv4MappedToIPv6) address = address.MapToIPv4();
        if (IPAddress.IsLoopback(address)) return true;
        return Addresses().Where(a => a.Address.AddressFamily == address.AddressFamily && a.PrefixLength > 0)
            .Any(a => new System.Net.IPNetwork(a.Address.GetNetwork(a.PrefixLength), a.PrefixLength).Contains(address));
    }

    private static IPAddress GetNetwork(this IPAddress address, int prefix)
    {
        var bytes = address.GetAddressBytes();
        for (int i = 0; i < bytes.Length; i++) bytes[i] &= (byte)(0xff << (8 - Math.Clamp(prefix - i * 8, 0, 8)));
        return new IPAddress(bytes);
    }

    public static Task Listen(Host host, int port, Route route, CancellationToken ct) =>
        Listen(host, TcpListener.Create(port), route, ct);

    public static async Task Listen(Host host, TcpListener listener, Route route, CancellationToken ct)
    {
        using var server = listener;
        server.Start(32);
        var capacity = new SemaphoreSlim(32);
        while (!ct.IsCancellationRequested)
        {
            var tcp = await server.AcceptTcpClientAsync(ct);
            if ((route == Route.Local && !OnLink(((IPEndPoint)tcp.Client.RemoteEndPoint!).Address)) || !capacity.Wait(0))
            { tcp.Dispose(); continue; }
            tcp.NoDelay = true;
            _ = Task.Run(async () => {
                using (tcp) try { await host.Serve(tcp.GetStream(), route, ct); }
                finally { capacity.Release(); }
            });
        }
    }

    public static async Task Discover(string pin, CancellationToken ct)
    {
        using var udp = new UdpClient(Wire.DiscoveryPort);
        var reply = JsonSerializer.SerializeToUtf8Bytes(new { app = "lex", v = 1, name = Environment.MachineName, port = Wire.LanPort, pin });
        while (!ct.IsCancellationRequested)
        {
            var msg = await udp.ReceiveAsync(ct);
            if (msg.Buffer.AsSpan().SequenceEqual("LEX DISCOVER 1"u8) && OnLink(msg.RemoteEndPoint.Address))
                await udp.SendAsync(reply, msg.RemoteEndPoint, ct);
        }
    }

    public static (string host, int port) Endpoint(string address, int defaultPort)
    {
        if (!Uri.TryCreate("tcp://" + address.Trim(), UriKind.Absolute, out var uri) || uri.Host.Length == 0
            || uri.UserInfo.Length != 0 || uri.AbsolutePath != "/" || uri.Query.Length != 0 || uri.Fragment.Length != 0)
            throw new FormatException("Use a hostname or host:port");
        return (uri.IdnHost, uri.Port == -1 ? defaultPort : uri.Port);
    }

    private static async Task<string> Line(Stream stream, CancellationToken ct)
    {
        var bytes = new List<byte>();
        byte[] one = new byte[1];
        while (bytes.Count < 100)
        {
            await stream.ReadExactlyAsync(one, ct);
            if (one[0] == 10) return Encoding.ASCII.GetString(bytes.ToArray());
            bytes.Add(one[0]);
        }
        throw new InvalidDataException("Invalid relay response");
    }

    public static async Task RelayWorker(Host host, Store store, Action<string> status, CancellationToken ct)
    {
        string lastError = "";
        while (!ct.IsCancellationRequested)
        {
            var cfg = store.Snapshot;
            if (cfg.Relay.Length == 0 || cfg.RelaySecret.Length == 0 || !cfg.Peers.Any(p => p.Internet))
            { await Task.Delay(2000, ct); continue; }
            try
            {
                using var tcp = new TcpClient { NoDelay = true };
                var (address, port) = Endpoint(cfg.Relay, 443);
                using var setup = CancellationTokenSource.CreateLinkedTokenSource(ct);
                setup.CancelAfter(TimeSpan.FromSeconds(12));
                await tcp.ConnectAsync(address, port, setup.Token);
                using var outer = new SslStream(tcp.GetStream());
                await outer.AuthenticateAsClientAsync(new SslClientAuthenticationOptions { TargetHost = address }, setup.Token);
                byte[] request = Encoding.ASCII.GetBytes($"WAIT {cfg.RelayRoute} {cfg.RelaySecret}\n");
                await outer.WriteAsync(request, setup.Token);
                if (await Line(outer, setup.Token) != "READY") throw new IOException("Relay registration rejected");
                lastError = "";
                setup.CancelAfter(TimeSpan.FromSeconds(85));
                var line = await Line(outer, setup.Token);
                if (line == "IDLE") continue;
                if (line != "GO") throw new IOException("Unexpected relay reply");
                await host.Serve(outer, Route.Relayed, ct);
            }
            catch (Exception ex) when (!ct.IsCancellationRequested)
            {
                if (ex.Message != lastError) { status("Relay: " + ex.Message); lastError = ex.Message; }
                await Task.Delay(2500, ct);
            }
        }
    }
}
