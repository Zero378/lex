using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text.Json.Nodes;
using Lex.Core;

namespace Lex.Windows;

internal sealed class DesktopInput
{
    [StructLayout(LayoutKind.Sequential)]
    private struct Mouse { public int X, Y; public uint Data, Flags, Time; public UIntPtr Extra; }
    [StructLayout(LayoutKind.Sequential)]
    private struct Key { public ushort Vk, Scan; public uint Flags, Time; public UIntPtr Extra; }
    [StructLayout(LayoutKind.Explicit)]
    private struct Payload { [FieldOffset(0)] public Mouse Mouse; [FieldOffset(0)] public Key Key; }
    [StructLayout(LayoutKind.Sequential)]
    private struct InputEvent { public uint Type; public Payload Data; }
    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint count, InputEvent[] events, int size);

    private readonly HashSet<ushort> heldKeys = [];
    private readonly HashSet<string> heldButtons = [];
    private static readonly Dictionary<string, ushort> Keys = new()
    {
        ["Ctrl"] = 0x11, ["Alt"] = 0x12, ["Shift"] = 0x10, ["Esc"] = 0x1b, ["Enter"] = 0x0d,
        ["F5"] = 0x74, ["B"] = 0x42, ["Tab"] = 9, ["Backspace"] = 8, ["Delete"] = 0x2e, ["Left"] = 0x25, ["Right"] = 0x27,
        ["Up"] = 0x26, ["Down"] = 0x28, ["VolumeUp"] = 0xaf, ["VolumeDown"] = 0xae,
        ["Mute"] = 0xad, ["PlayPause"] = 0xb3, ["Next"] = 0xb0, ["Previous"] = 0xb1,
        ["A"] = 0x41, ["C"] = 0x43, ["V"] = 0x56, ["X"] = 0x58, ["Z"] = 0x5a, ["S"] = 0x53
    };

    private static void Emit(InputEvent e)
    {
        if (SendInput(1, [e], Marshal.SizeOf<InputEvent>()) != 1)
            throw new IOException("Windows refused desktop input", new Win32Exception(Marshal.GetLastWin32Error()));
    }
    private static void MouseEvent(uint flags, int x = 0, int y = 0, int data = 0) =>
        Emit(new() { Data = new() { Mouse = new() { Flags = flags, X = x, Y = y, Data = unchecked((uint)data) } } });
    private static void KeyEvent(ushort vk, ushort scan, uint flags) =>
        Emit(new() { Type = 1, Data = new() { Key = new() { Vk = vk, Scan = scan, Flags = flags } } });

    private void Button(string button, bool down)
    {
        if (heldButtons.Contains(button) == down) return;
        var flag = (button, down) switch {
            ("left", true) => 2u, ("left", false) => 4u, ("right", true) => 8u, ("right", false) => 16u,
            _ => throw new InvalidDataException("Unknown button")
        };
        MouseEvent(flag);
        if (down) heldButtons.Add(button); else heldButtons.Remove(button);
    }
    private void Toggle(ushort vk, bool down)
    {
        if (heldKeys.Contains(vk) == down) return;
        uint flags = vk is >= 0x25 and <= 0x28 or 0x2e or >= 0xad and <= 0xb3 ? 1u : 0u;
        KeyEvent(vk, 0, flags | (down ? 0u : 2u));
        if (down) heldKeys.Add(vk); else heldKeys.Remove(vk);
    }
    private void Click(string button) { Button(button, true); Button(button, false); }
    private void TapKey(ushort vk) { Toggle(vk, true); Toggle(vk, false); }

    public void Apply(JsonObject m)
    {
        switch (m.Str("op"))
        {
            case "move": MouseEvent(1, Math.Clamp(m.Int("x"), -8192, 8192), Math.Clamp(m.Int("y"), -8192, 8192)); break;
            case "scroll": MouseEvent(0x800, data: Math.Clamp(m.Int("y"), -2400, 2400)); break;
            case "button": Button(m.Str("button"), m.Flag("down")); break;
            case "click":
                Click(m.Str("button", "left"));
                if (m.Flag("twice")) Click("left");
                break;
            case "key":
                if (!Keys.TryGetValue(m.Str("key"), out var vk)) throw new InvalidDataException("Unknown key");
                if (m.ContainsKey("down")) Toggle(vk, m.Flag("down")); else TapKey(vk);
                break;
            case "shortcut":
                if (m.Str("key") is not ("A" or "C" or "V" or "X" or "Z" or "S")) throw new InvalidDataException("Unknown shortcut");
                var ctrl = Keys["Ctrl"];
                bool wasHeld = heldKeys.Contains(ctrl);
                Toggle(ctrl, true);
                try { TapKey(Keys[m.Str("key")]); } finally { if (!wasHeld) Toggle(ctrl, false); }
                break;
            case "text":
                string value = m.Str("text");
                if (value.Length > 4096) throw new InvalidDataException("Send up to 4096 characters at once");
                foreach (char c in value) { KeyEvent(0, c, 4); KeyEvent(0, c, 6); }
                break;
            case "point":
                var button = m.Str("button", "left");
                if (button is not ("left" or "right")) throw new InvalidDataException("Invalid click");
                var screens = Screen.AllScreens;
                int i = m.Int("monitor");
                if ((uint)i >= screens.Length) throw new InvalidDataException("Monitor disconnected");
                var r = screens[i].Bounds;
                var all = SystemInformation.VirtualScreen;
                int x = r.X + (int)((long)Math.Clamp(m.Int("x"), 0, 10000) * (r.Width - 1) / 10000);
                int y = r.Y + (int)((long)Math.Clamp(m.Int("y"), 0, 10000) * (r.Height - 1) / 10000);
                MouseEvent(0xC001, (int)((long)(x - all.Left) * 65535 / Math.Max(1, all.Width - 1)),
                    (int)((long)(y - all.Top) * 65535 / Math.Max(1, all.Height - 1)));
                Click(button);
                break;
            case "release": Release(); break;
            default: throw new InvalidDataException("Unknown input operation");
        }
    }
    public void Release()
    {
        foreach (var b in heldButtons.ToArray()) try { Button(b, false); } catch (IOException) { }
        foreach (var k in heldKeys.ToArray()) try { Toggle(k, false); } catch (IOException) { }
    }
}
