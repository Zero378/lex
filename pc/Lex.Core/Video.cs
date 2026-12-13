using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json.Nodes;

namespace Lex.Core;

public interface IVideoDesktop
{
    IVideoSource StartVideo(int monitor, int edge);
}

public interface IVideoSource : IDisposable
{
    int Width { get; }
    int Height { get; }
    ScreenPointer? Read(byte[] bgrx);
}

internal sealed class VideoEncoder : IDisposable
{
    [DllImport("lexvp8", CallingConvention = CallingConvention.Cdecl)]
    private static extern IntPtr lex_create(int width, int height, int fps, int kbps);
    [DllImport("lexvp8", CallingConvention = CallingConvention.Cdecl)]
    private static extern int lex_encode(IntPtr codec, byte[] input, int length, [Out] byte[] output, int capacity);
    [DllImport("lexvp8", CallingConvention = CallingConvention.Cdecl)]
    private static extern void lex_free(IntPtr codec);
    private IntPtr codec;
    private readonly byte[] packet = new byte[Wire.MaxFrame];
    public readonly byte[] Pixels;
    public VideoEncoder(int width, int height, int fps, int kbps)
    {
        if (width is < 2 or > 1280 || height is < 2 or > 1280) throw new IOException("Unsupported video size");
        Pixels = new byte[width * height * 4];
        codec = lex_create(width, height, fps, kbps);
        if (codec == IntPtr.Zero) throw new IOException("Video encoder unavailable");
    }
    public ReadOnlyMemory<byte> Encode()
    {
        int count = lex_encode(codec, Pixels, Pixels.Length, packet, packet.Length);
        if (count < 0) throw new IOException("Video encoding failed");
        return packet.AsMemory(0, count);
    }
    public void Dispose() => lex_free(Interlocked.Exchange(ref codec, IntPtr.Zero));
}

public sealed partial class Host
{
    // Acknowledgements limit queued video without imposing a round trip per frame.
    // Never skip already encoded VP8 packets. Wait for credit BEFORE capturing new pixels.
    private async Task StreamVideo(Stream stream, Session session, JsonObject request, CancellationToken ct)
    {
        if (desktop is not IVideoDesktop video) throw new IOException("Video unavailable");
        int fps = Math.Clamp(request.Int("fps"), 15, 60);
        bool local = session.Route == Route.Local;
        int edge = local && fps <= 30 ? 1280 : local || fps <= 30 ? 960 : 640;
        int kbps = local ? 4000 : 1450;
        int window = Math.Clamp(request.Int("window"), 2, 8);
        using var credits = new SemaphoreSlim(window, window);
        using var lifetime = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var token = lifetime.Token;
        int sent = 0;
        bool requestedCompact = false;
        async Task Acks()
        {
            try
            {
                for (int expected = 1; ; expected++)
                {
                    var m = await stream.Read(token);
                    if (m.Str("op") != "videoAck" || m.Int("seq") != expected || expected > Volatile.Read(ref sent))
                        throw new InvalidDataException("Invalid video acknowledgement");
                    Volatile.Write(ref requestedCompact, m.Flag("compact"));
                    credits.Release();
                }
            }
            finally { lifetime.Cancel(); }
        }

        var monitors = desktop.Monitors();
        if (monitors.Length == 0) throw new IOException("No monitors available");
        int monitor = Math.Clamp(request.Int("monitor"), 0, monitors.Length - 1);
        var acks = Acks();
        VideoEncoder? encoder = null;
        IVideoSource? capture = null;
        try
        {
            var timer = Stopwatch.StartNew();
            double due = 0;
            long lastSent = -500;
            int repeats = 0;
            bool compact = false;
            double nextResize = 0;
            ScreenPointer? lastPointer = null;
            while (!token.IsCancellationRequested)
            {
                var wait = due - timer.Elapsed.TotalMilliseconds;
                if (wait >= 1) await Task.Delay(TimeSpan.FromMilliseconds(wait), token);
                if (!await credits.WaitAsync(TimeSpan.FromSeconds(6), token)) throw new IOException("Video receiver stalled");
                Require(session, Access.Screen);
                var now = timer.Elapsed.TotalMilliseconds;
                due = Math.Max(now - 2, due) + 1000d / fps;
                ScreenPointer? pointer = null;
                ReadOnlyMemory<byte> frame = default;
                if (!ScreenPaused)
                {
                    // The smaller PiP picture starts on a new keyframe, without a new TLS handshake.
                    var requested = Volatile.Read(ref requestedCompact);
                    if (now >= nextResize && requested != compact)
                    {
                        compact = requested;
                        nextResize = now + 750;
                        encoder?.Dispose();
                        encoder = null;
                        capture?.Dispose();
                        capture = null;
                    }
                    capture ??= video.StartVideo(monitor, compact ? 512 : edge);
                    int rate = compact ? (local ? 1200 : 800) : kbps;
                    encoder ??= new VideoEncoder(capture.Width, capture.Height, fps, rate);
                    pointer = capture.Read(encoder.Pixels);
                    frame = encoder.Encode();
                }
                if (ScreenPaused || encoder is null)
                {
                    encoder?.Dispose();
                    encoder = null;
                    capture?.Dispose();
                    capture = null;
                    SetViewing(-1);
                    await stream.Send(new { op = "paused", seq = Interlocked.Increment(ref sent) }, token);
                    due = now + 350;
                    repeats = 0;
                    continue;
                }
                SetViewing(monitor);
                repeats = frame.IsEmpty ? Math.Min(12, repeats + 1) : 0;
                if (repeats == 12 && pointer == lastPointer) due = now + 80;
                if (frame.IsEmpty && pointer == lastPointer && timer.ElapsedMilliseconds - lastSent < 500)
                {
                    credits.Release();
                    continue;
                }
                lastPointer = pointer;
                lastSent = timer.ElapsedMilliseconds;
                await stream.Send(new { op = "video", seq = Interlocked.Increment(ref sent), monitor, monitors,
                    capture!.Width, capture.Height, fps, pointer, same = frame.IsEmpty }, token);
                if (!frame.IsEmpty) await Wire.WriteFrame(stream, frame, token);
            }
        }
        finally
        {
            lifetime.Cancel();
            encoder?.Dispose();
            capture?.Dispose();
            try { await acks; } catch (Exception) when (token.IsCancellationRequested) { }
        }
    }
}
