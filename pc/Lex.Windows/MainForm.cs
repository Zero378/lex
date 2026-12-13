using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Lex.Core;
using QRCoder;

namespace Lex.Windows;

internal sealed partial class MainForm : Form
{
    private readonly Store store;
    private readonly Host host;
    private readonly CancellationTokenSource life = new();
    private CancellationTokenSource relayLife;
    private Form? pairing;
    private NotifyIcon? tray;
    private string? displayedRecipientKey;

    public MainForm(X509Certificate2 certificate, Store store)
    {
        this.store = store;
        host = new Host(certificate, store, new WindowsDesktop(this));
        relayLife = CancellationTokenSource.CreateLinkedTokenSource(life.Token);
        BuildWindow();
        host.PhoneChanged += () => {
            if (IsHandleCreated && !IsDisposed) BeginInvoke(RefreshPhone);
        };
        AllowDrop = true;
        string? dropTarget = null;
        DragEnter += (_, e) => {
            dropTarget = displayedRecipientKey;
            e.Effect = e.Data?.GetDataPresent(DataFormats.FileDrop) == true ? DragDropEffects.Copy : DragDropEffects.None;
        };
        DragDrop += (_, e) => { if (e.Data?.GetData(DataFormats.FileDrop) is string[] paths) Offer(paths, dropTarget); };
        Shown += (_, _) => {
            RefreshPeers(); RefreshFolders();
            Launch(() => Network.Listen(host, Wire.LanPort, Route.Local, life.Token), "Local listener");
            Launch(() => Network.Listen(host, Wire.DirectPort, Route.Direct, life.Token), "Internet listener");
            Launch(() => Network.Discover(host.Pin, life.Token), "Discovery");
            StartRelay();
        };
        FormClosing += (_, _) => { host.Disconnect(); life.Cancel(); };
        FormClosed += (_, _) => { tray?.ContextMenuStrip?.Dispose(); tray?.Dispose(); };
    }

    // Only an explicit owner action leaves Lex running in the notification area. Close still exits.
    private void MoveToTray()
    {
        if (pairing != null) { pairing.Activate(); return; }
        if (tray == null)
        {
            var menu = new ContextMenuStrip();
            menu.Items.Add("Open Lex", null, (_, _) => RestoreWindow());
            var privacy = menu.Items.Add("Pause screen sharing", null, (_, _) => pauseScreen.Checked = !pauseScreen.Checked);
            var end = menu.Items.Add("Disconnect session", null, (_, _) => host.Disconnect());
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Exit Lex", null, (_, _) => Close());
            menu.Opening += (_, _) => {
                privacy.Text = host.ScreenPaused ? "Resume screen sharing" : "Pause screen sharing";
                end.Enabled = host.ActiveKey != null || host.Recoverable;
                end.Text = host.Recoverable ? "Stop reconnecting" : "Disconnect session";
            };
            tray = new NotifyIcon { Icon = Icon, ContextMenuStrip = menu };
            tray.DoubleClick += (_, _) => RestoreWindow();
            tray.BalloonTipClicked += (_, _) => RestoreWindow();
        }
        RefreshPhone();
        tray.Visible = true;
        Hide();
    }

    internal void RestoreWindow()
    {
        if (IsDisposed) return;
        Show();
        if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
        Activate();
        if (tray != null) tray.Visible = false;
    }

    private async void Launch(Func<Task> run, string label)
    {
        try { await Task.Run(run); }
        catch (OperationCanceledException) { }
        catch (Exception ex) { if (!life.IsCancellationRequested) Report(label + ": " + ex.Message); }
    }
    private void StartRelay()
    {
        var ct = relayLife.Token;
        for (int i = 0; i < 6; i++) Launch(() => Network.RelayWorker(host, store, Report, ct), "Relay");
    }

    private void OpenPairing()
    {
        if (pairing != null) { pairing.Activate(); return; }
        var addresses = Network.LocalAddresses();
        if (addresses.Length == 0) throw new IOException("Connect the PC to Wi-Fi, Ethernet or the phone hotspot");
        var cfg = new { app = "lex", v = 1, hosts = addresses, port = Wire.LanPort, pin = host.Pin, name = Environment.MachineName };
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(JsonSerializer.Serialize(cfg), QRCodeGenerator.ECCLevel.M);
        using var png = new PngByteQRCode(data);
        using var buf = new MemoryStream(png.GetGraphic(6)); using var src = Image.FromStream(buf);
        var qr = new PictureBox { Dock = DockStyle.Top, Height = 290, Image = new Bitmap(src),
            BackColor = Color.White, SizeMode = PictureBoxSizeMode.Zoom, AccessibleName = "Pairing QR code" };
        var dlg = Dialog("Pair a phone", new(472, 530), out var body);
        body.Controls.Add(Caption(Environment.MachineName, 16, true));
        body.Controls.Add(Caption("Open Lex on your phone and tap Scan QR code."));
        var remaining = Caption("Pairing closes in 2:00", 10, true);
        remaining.ForeColor = Pine;
        body.Controls.Add(remaining);
        body.Controls.Add(qr);
        body.Controls.Add(Caption("Manual IP entry", 11, true));
        body.Controls.Add(Caption(string.Join("  ·  ", addresses)));
        var deadline = Environment.TickCount64 + 120000;
        var timeout = new System.Windows.Forms.Timer { Interval = 500 };
        timeout.Tick += (_, _) => {
            var seconds = (deadline - Environment.TickCount64 + 999) / 1000;
            if (seconds <= 0) dlg.Close();
            else remaining.Text = $"Pairing closes in {seconds / 60}:{seconds % 60:00}";
        };
        dlg.FormClosed += (_, _) => { timeout.Dispose(); qr.Image?.Dispose(); host.Pairing(false); pairing = null; };
        host.Pairing(true); pairing = dlg; dlg.Show(this); timeout.Start();
    }

    public Task<bool> ConfirmPair(string name, string code, CancellationToken ct)
    {
        var result = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        BeginInvoke(() => {
            if (ct.IsCancellationRequested || pairing is null) { result.TrySetResult(false); return; }
            var dlg = Dialog("Confirm pairing", new(442, 218), out var panel);
            panel.Controls.Add(Caption("Compare this code on " + name));
            var comparison = Caption(code, 24, true); comparison.ForeColor = Pine;
            panel.Controls.Add(comparison);
            panel.Controls.Add(Row(ActionButton("Codes match", () => { result.TrySetResult(true); dlg.Close(); }, primary: true),
                ActionButton("Decline", () => dlg.Close())));
            var cancel = ct.Register(() => { if (!IsDisposed && IsHandleCreated) BeginInvoke(() => { if (!dlg.IsDisposed) dlg.Close(); }); });
            dlg.FormClosed += (_, _) => { cancel.Dispose(); result.TrySetResult(false); };
            dlg.Show(pairing);
        });
        return result.Task;
    }

    private void RefreshPhone()
    {
        var status = host.Phone;
        string power = status?.Battery is int battery
            ? $"   ·   Battery {battery}%" + (status.Charging ? " (charging)" : "") : "";
        connection.Text = status != null ? "Connected   ·   " + host.Connection + power
            : host.Recoverable ? "Connection lost   ·   Waiting for the phone" : "No active session";
        if (tray != null)
        {
            var summary = "Lex · " + connection.Text;
            tray.Text = summary.Length > 127 ? summary[..127] : summary;
        }
        ringPhone.Tag = status;
        ringPhone.Visible = status?.CanRing == true;
        ringPhone.Text = status?.Ringing == true ? "Stop ringing" : "Ring phone";
        ringHint.Visible = status is { CanRing: false };
    }
    private void RefreshPeers()
    {
        var selected = (phones.SelectedItem as Peer)?.Key ?? host.ActiveKey;
        var peers = store.Snapshot.Peers;
        if (!phones.Items.Cast<Peer>().SequenceEqual(peers))
        {
            phones.Items.Clear(); phones.Items.AddRange(peers.Cast<object>().ToArray());
            phones.SelectedItem = peers.FirstOrDefault(p => p.Key == selected) ?? peers.FirstOrDefault();
        }
        RefreshPhone();
        var active = host.ActiveKey != null;
        bool waiting = host.Recoverable;
        connection.BackColor = active ? Color.FromArgb(214, 244, 225) : Color.FromArgb(229, 236, 231);
        connection.ForeColor = active ? Pine : Muted;
        disconnect.Visible = active || waiting;
        disconnect.Text = waiting ? "Stop reconnecting" : "Disconnect session";
        pause.Enabled = active;
        pauseScreen.Visible = peers.Length > 0 || pauseScreen.Checked;
        emptyPhones.Visible = peers.Length == 0;
        permissions.Visible = phones.SelectedItem is Peer;
        RefreshRecipient();
    }
    private void ShowPeer()
    {
        var p = phones.SelectedItem as Peer;
        foreach (var g in grants) g.Value.Checked = p?.Access.HasFlag(g.Key) == true;
        internet.Checked = p?.Internet == true;
        RefreshRecipient();
    }
    private Peer? FileRecipient()
    {
        var key = host.ActiveKey ?? (phones.SelectedItem as Peer)?.Key;
        return store.Snapshot.Peers.FirstOrDefault(p => p.Key == key);
    }
    private void RefreshRecipient()
    {
        var target = FileRecipient();
        displayedRecipientKey = target?.Key;
        chooseFiles.Enabled = target?.Access.HasFlag(Access.Files) == true;
        recipient.Text = target == null ? "Pair a phone in Devices first"
            : !chooseFiles.Enabled ? $"{target.Name}  ·  File access is off"
            : target.Key == host.ActiveKey ? $"{target.Name}  ·  Connected" : $"{target.Name}  ·  Send on reconnect";
        if (phones.SelectedItem is Peer selected)
        {
            int count = grants.Keys.Count(k => selected.Access.HasFlag(k));
            var state = selected.Key == host.ActiveKey ? "Connected" : "Paired";
            selectedPhone.Text = $"{state}   ·   {count} of {grants.Count} permissions enabled   ·   " +
                (selected.Internet ? "Internet allowed" : "Local only");
        }
    }
    private void SavePermissions()
    {
        if (phones.SelectedItem is not Peer p) return;
        if (internet.Checked && string.IsNullOrWhiteSpace(store.Snapshot.Direct) && string.IsNullOrWhiteSpace(store.Snapshot.Relay))
            throw new InvalidOperationException("Save a direct or relay address in Internet access first.");
        host.SetAccess(p.Key, grants.Where(g => g.Value.Checked).Aggregate(Access.None, (a,g) => a | g.Key), internet.Checked);
        RefreshPeers(); Report("Permissions saved");
    }
    private void Revoke()
    {
        if (phones.SelectedItem is Peer p && MessageBox.Show(this, $"End access for {p.Name}? Pair locally to trust it again.",
            "Revoke phone", MessageBoxButtons.YesNo) == DialogResult.Yes)
        { host.Revoke(p.Key); RefreshPeers(); Report("Phone revoked"); }
    }
    private void SelectFolder(bool receive)
    {
        using var picker = new FolderBrowserDialog();
        if (picker.ShowDialog(this) != DialogResult.OK) return;
        store.Change(s => receive ? s with { ReceiveDir = picker.SelectedPath } : s with { ShareDir = picker.SelectedPath });
        host.Disconnect(); RefreshFolders();
    }
    private void RefreshFolders()
    { receiver.Text = store.Snapshot.ReceiveDir; shared.Text = store.Snapshot.ShareDir is { Length: > 0 } path ? path : "Individually offered files only"; }
    private void OpenReceiveFolder()
    {
        var path = store.Snapshot.ReceiveDir;
        Directory.CreateDirectory(path);
        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(path) { UseShellExecute = true })?.Dispose();
    }
    private void ChooseFiles()
    {
        // The connection may change while the picker is open.
        var key = displayedRecipientKey;
        using var dialog = new OpenFileDialog { Multiselect = true };
        if (dialog.ShowDialog(this) == DialogResult.OK) Offer(dialog.FileNames, key);
    }
    private void Offer(string[] paths, string? expectedKey)
    {
        var p = FileRecipient();
        if (expectedKey != p?.Key) { RefreshRecipient(); Report("Recipient changed. Review the phone in Files and try again."); return; }
        if (p == null || !p.Access.HasFlag(Access.Files)) { Report("Select a paired phone with file permission first"); return; }
        if (phones.SelectedItem is Peer selected && selected.Key != p.Key &&
            MessageBox.Show(this, $"Send to the connected phone {p.Name}? You selected {selected.Name} in Devices.",
                "Confirm recipient", MessageBoxButtons.YesNo, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.Yes)
            return;
        try
        {
            var count = host.OfferFiles(p.Key, paths);
            Report(count switch {
                0 => "Choose files to send. Folders cannot be sent.",
                1 => $"Offered 1 file to {p.Name}",
                _ => $"Offered {count} files to {p.Name}"
            });
        }
        catch (Exception ex) { Report(ex.Message); }
    }
    private void SaveRoutes()
    {
        string d = direct.Text.Trim(), r = relay.Text.Trim(), k = secret.Text.Trim();
        if (d.Length > 0) Network.Endpoint(d, Wire.DirectPort);
        if (r.Length > 0)
        {
            Network.Endpoint(r, 443);
            if (k.Length < 32 || k.Any(c => c <= ' ' || c >= 127)) throw new FormatException("Use the relay's registration secret (at least 32 ASCII characters)");
        }
        store.Change(s => s with { Direct = d, Relay = r, RelaySecret = k });
        relayLife.Cancel(); relayLife.Dispose(); relayLife = CancellationTokenSource.CreateLinkedTokenSource(life.Token);
        StartRelay(); Report("Routes saved");
    }
    public void Report(string value)
    {
        if (IsDisposed || !IsHandleCreated) return;
        BeginInvoke(() => {
            notice.Text = value;
            RefreshPeers();
            if (value.StartsWith("Paired ")) pairing?.Close();
            if (tray?.Visible == true && value.StartsWith("Connected to "))
                tray.ShowBalloonTip(4000, "Lex · Phone connected", host.Connection, ToolTipIcon.Info);
        });
    }
    private static string Bytes(long bytes) => bytes >= 1024 * 1024
        ? $"{bytes / 1048576d:N1} MiB" : bytes >= 1024 ? $"{bytes / 1024d:N1} KiB" : $"{bytes} B";

    public void ReportProgress(string name, long bytes, long total)
    {
        if (IsDisposed || !IsHandleCreated) return;
        BeginInvoke(() => {
            transfer.Text = name;
            int permille = total == 0 ? 1000 : (int)Math.Clamp(bytes * 1000d / total, 0, 1000);
            progress.Value = permille;
            transferDetail.Text = $"{permille / 10}%   ·   {Bytes(bytes)} of {Bytes(total)}";
        });
    }
}
