using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using Lex.Core;

namespace Lex.Windows;

internal sealed partial class WindowsDesktop : IVideoDesktop
{
    public IVideoSource StartVideo(int monitor, int edge) => new VideoCapture(monitor, edge);

    // Scale directly into a reusable surface. A 4K desktop never needs a 4K staging bitmap.
    private sealed class VideoCapture : IVideoSource
    {
        [DllImport("user32.dll")] private static extern IntPtr GetDC(IntPtr hwnd);
        [DllImport("user32.dll")] private static extern int ReleaseDC(IntPtr hwnd, IntPtr dc);
        [DllImport("gdi32.dll")] private static extern int SetStretchBltMode(IntPtr dc, int mode);
        [DllImport("gdi32.dll")] private static extern bool StretchBlt(IntPtr dst, int x, int y, int w, int h,
            IntPtr src, int sx, int sy, int sw, int sh, uint op);
        [DllImport("winmm.dll")] private static extern uint timeBeginPeriod(uint period);
        [DllImport("winmm.dll")] private static extern uint timeEndPeriod(uint period);

        private readonly int monitor;
        private readonly Rectangle bounds;
        private readonly string name;
        private readonly Bitmap bitmap;
        private readonly bool highResolution;
        public int Width => bitmap.Width;
        public int Height => bitmap.Height;

        public VideoCapture(int monitor, int edge)
        {
            this.monitor = monitor;
            var screen = Screen.AllScreens[monitor];
            bounds = screen.Bounds;
            name = screen.DeviceName;
            double scale = Math.Min(1, (double)edge / Math.Max(bounds.Width, bounds.Height));
            int Even(int n) => Math.Max(2, (int)(n * scale) & ~1);
            bitmap = new Bitmap(Even(bounds.Width), Even(bounds.Height), PixelFormat.Format32bppRgb);
            highResolution = timeBeginPeriod(1) == 0;
        }

        public ScreenPointer? Read(byte[] bgrx)
        {
            var screens = Screen.AllScreens;
            if (monitor >= screens.Length || screens[monitor].Bounds != bounds || screens[monitor].DeviceName != name)
                throw new IOException("Display configuration changed");
            int w = Width, h = Height;
            using (var g = Graphics.FromImage(bitmap))
            {
                var dst = g.GetHdc();
                var src = GetDC(IntPtr.Zero);
                try
                {
                    SetStretchBltMode(dst, 3); // COLORONCOLOR
                    if (src == IntPtr.Zero || !StretchBlt(dst, 0, 0, w, h, src,
                        bounds.Left, bounds.Top, bounds.Width, bounds.Height, 0x00CC0020))
                        throw new IOException("Desktop unavailable");
                }
                finally
                {
                    if (src != IntPtr.Zero) ReleaseDC(IntPtr.Zero, src);
                    g.ReleaseHdc(dst);
                }
            }
            var data = bitmap.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb);
            try
            {
                if (data.Stride != w * 4 || bgrx.Length != w * h * 4) throw new IOException("Unexpected screen layout");
                Marshal.Copy(data.Scan0, bgrx, 0, bgrx.Length);
            }
            finally { bitmap.UnlockBits(data); }
            return Pointer(bounds);
        }

        public void Dispose()
        {
            bitmap.Dispose();
            if (highResolution) timeEndPeriod(1);
        }
    }
}
