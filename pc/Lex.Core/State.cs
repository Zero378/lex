using System.Text.Json.Nodes;

namespace Lex.Core;

[Flags]
public enum Access { None = 0, Input = 1, Files = 2, Clipboard = 4, Screen = 8, Media = 16 }
public enum Route { Local, Direct, Relayed }
public record Peer(string Key, string Name, Access Access, bool Internet);
public record PhoneStatus(string Session, int? Battery, bool Charging, bool CanRing, bool Ringing);
public record Playback(string Id, string Title, string Artist, long PositionMs, long DurationMs, bool Playing, bool CanSeek);

public interface IMediaDesktop
{
    Task<Playback?> NowPlaying(CancellationToken ct);
    Task<bool> Seek(string trackId, long positionMs, CancellationToken ct);
}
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

public record ScreenPointer(int X, int Y);
public record ScreenCapture(byte[] Jpeg, ScreenPointer? Pointer);
public readonly record struct PictureQuality(int Edge, long JpegQuality)
{
    // Clients select a preset. They cannot request arbitrary allocations on the PC.
    public static PictureQuality Select(bool low, int edge) => (low ? 640 : edge) switch {
        640 => new(640, 35),
        960 => new(960, 50),
        1920 => new(1920, 80),
        _ => new(1280, 65)
    };
}

public interface IDesktop
{
    Task<bool> ConfirmPair(string name, string code, CancellationToken ct);
    void Input(JsonObject command);
    void Release();
    Task<string> Clipboard(bool read, string value, CancellationToken ct);
    string[] Monitors();
    ScreenCapture Capture(int monitor, PictureQuality quality);
    void Status(string message);
    void Progress(string name, long bytes, long total);
}
