using System.Text.Json.Nodes;

namespace Lex.Core;

[Flags]
public enum Access { None = 0, Input = 1, Files = 2, Clipboard = 4, Screen = 8 }
public enum Route { Local, Direct, Relayed }
public record Peer(string Key, string Name, Access Access, bool Internet);
public record Offer(string Key, string Path)
{
    public string Delivery { get; init; } = Wire.Token();
}
public record Settings
{
    public Peer[] Peers { get; init; } = [];
    public Offer[] Offers { get; init; } = [];
    public string ReceiveDir { get; init; } = "";
    public string ShareDir { get; init; } = "";
    public string Direct { get; init; } = "";
    public string Relay { get; init; } = "";
    public string RelaySecret { get; init; } = "";
    public string RelayRoute { get; init; } = Wire.Token();
}

public sealed class Store(Settings initial, Action<Settings> persist)
{
    private readonly object gate = new();
    private Settings state = initial;
    public Settings Snapshot { get { lock (gate) return state; } }
    public void Change(Func<Settings, Settings> edit)
    {
        lock (gate)
        {
            var next = edit(state);
            persist(next);
            state = next;
        }
    }
}

public interface IDesktop
{
    Task<bool> ConfirmPair(string name, string code, CancellationToken ct);
    void Input(JsonObject command);
    void Release();
    Task<string> Clipboard(bool read, string value, CancellationToken ct);
    string[] Monitors();
    byte[] Capture(int monitor, bool low);
    void Status(string message);
    void Progress(string name, long bytes, long total);
}
