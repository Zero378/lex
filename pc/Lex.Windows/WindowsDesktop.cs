using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Text.Json.Nodes;
using Lex.Core;

namespace Lex.Windows;

internal sealed class WindowsDesktop(MainForm form) : IDesktop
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
    public byte[] Capture(int monitor, bool low)
    {
        var bounds = Screen.AllScreens[monitor].Bounds;
        using var full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb);
        using (var graphics = Graphics.FromImage(full)) graphics.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
        double scale = Math.Min(1, (low ? 640d : 1280d) / Math.Max(bounds.Width, bounds.Height));
        using var small = new Bitmap(Math.Max(1, (int)(bounds.Width * scale)), Math.Max(1, (int)(bounds.Height * scale)));
        using (var graphics = Graphics.FromImage(small))
        {
            graphics.InterpolationMode = InterpolationMode.Bilinear;
            graphics.DrawImage(full, 0, 0, small.Width, small.Height);
        }
        using var output = new MemoryStream();
        using var parameters = new EncoderParameters(1);
        parameters.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, low ? 35L : 65L);
        small.Save(output, ImageCodecInfo.GetImageEncoders().First(x => x.FormatID == ImageFormat.Jpeg.Guid), parameters);
        return output.ToArray();
    }
}
