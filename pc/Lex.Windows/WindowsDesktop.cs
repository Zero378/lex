using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Text.Json.Nodes;
using Lex.Core;

namespace Lex.Windows;

internal sealed partial class WindowsDesktop(MainForm form) : IDesktop
{
    private readonly DesktopInput input = new();
    private long lastProgress;
    public void Input(JsonObject m) => input.Apply(m);
    public void Release() => input.Release();
    public Task<bool> ConfirmPair(string name, string code, CancellationToken ct) => form.ConfirmPair(name, code, ct);
    public void Status(string value) => form.Report(value);
    public void Progress(string name, long bytes, long total)
    {
        long now = Environment.TickCount64;
        if (bytes != total && now - Interlocked.Read(ref lastProgress) < 180) return;
        Interlocked.Exchange(ref lastProgress, now);
        form.ReportProgress(name, bytes, total);
    }

    public async Task<string> Clipboard(bool read, string value, CancellationToken ct)
    {
        return await form.InvokeAsync(() => {
            if (read) return System.Windows.Forms.Clipboard.GetText();
            if (value.Length == 0) System.Windows.Forms.Clipboard.Clear();
            else System.Windows.Forms.Clipboard.SetText(value);
            return "";
        }, ct);
    }
    public string[] Monitors() => Screen.AllScreens.Select(s => s.DeviceName).ToArray();
    [StructLayout(LayoutKind.Sequential)]
    private struct CursorInfo
    {
        public int Size, Flags;
        public nint Handle;
        public Point Position;
    }

    [DllImport("user32.dll")]
    private static extern bool GetCursorInfo(ref CursorInfo info);

    private static ScreenPointer? Pointer(Rectangle bounds)
    {
        var info = new CursorInfo { Size = Marshal.SizeOf<CursorInfo>() };
        if (!GetCursorInfo(ref info) || info.Flags != 1 || !bounds.Contains(info.Position)) return null;
        static int Normalize(int offset, int extent) => (int)Math.Round(offset * 10000d / Math.Max(1, extent - 1));
        return new(Normalize(info.Position.X - bounds.Left, bounds.Width),
                   Normalize(info.Position.Y - bounds.Top, bounds.Height));
    }

    private static readonly ImageCodecInfo Jpeg = ImageCodecInfo.GetImageEncoders().First(x => x.FormatID == ImageFormat.Jpeg.Guid);

    public ScreenCapture Capture(int monitor, PictureQuality quality)
    {
        var bounds = Screen.AllScreens[monitor].Bounds;
        using var full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb);
        using (var graphics = Graphics.FromImage(full)) graphics.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
        double scale = Math.Min(1, (double)quality.Edge / Math.Max(bounds.Width, bounds.Height));
        using var small = new Bitmap(Math.Max(1, (int)(bounds.Width * scale)), Math.Max(1, (int)(bounds.Height * scale)));
        using (var graphics = Graphics.FromImage(small))
        {
            graphics.InterpolationMode = InterpolationMode.Bilinear;
            graphics.DrawImage(full, 0, 0, small.Width, small.Height);
        }
        // Detailed text benefits from a sharper picture. Keep noisy images within the framing limit.
        byte[] jpeg = Encode(small, quality.JpegQuality);
        if (jpeg.Length > Wire.MaxFrame) jpeg = Encode(small, 35);
        return new(jpeg, Pointer(bounds));
    }

    private static byte[] Encode(Bitmap bitmap, long quality)
    {
        using var output = new MemoryStream();
        using var parameters = new EncoderParameters(1);
        parameters.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
        bitmap.Save(output, Jpeg, parameters);
        return output.ToArray();
    }
}
