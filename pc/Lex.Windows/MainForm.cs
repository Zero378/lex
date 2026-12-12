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

    public MainForm(X509Certificate2 certificate, Store store)
    {
        this.store = store;
        host = new Host(certificate, store, new WindowsDesktop(this));
        relayLife = CancellationTokenSource.CreateLinkedTokenSource(life.Token);
        BuildWindow();
        AllowDrop = true;
        DragEnter += (_, e) => e.Effect = e.Data?.GetDataPresent(DataFormats.FileDrop) == true ? DragDropEffects.Copy : DragDropEffects.None;
        DragDrop += (_, e) => { if (e.Data?.GetData(DataFormats.FileDrop) is string[] paths) Offer(paths); };
        Shown += (_, _) => {
            RefreshPeers(); RefreshFolders();
            Launch(() => Network.Listen(host, Wire.LanPort, Route.Local, life.Token), "Local listener");
            Launch(() => Network.Listen(host, Wire.DirectPort, Route.Direct, life.Token), "Internet listener");
            Launch(() => Network.Discover(host.Pin, life.Token), "Discovery");
            StartRelay();
        };
        FormClosing += (_, _) => { host.Disconnect(); life.Cancel(); };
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
        var dlg = Dialog("Pair a phone", new(452, 495), out var body);
        body.Controls.Add(Caption(Environment.MachineName, 16, true));
        body.Controls.Add(Caption("Scan this code with Lex on your phone within two minutes."));
        body.Controls.Add(qr);
        body.Controls.Add(Caption("Manual IP entry", 11, true));
        body.Controls.Add(Caption(string.Join("  ·  ", addresses)));
        var timeout = new System.Windows.Forms.Timer { Interval = 120000 };
        timeout.Tick += (_, _) => dlg.Close();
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

    private void RefreshPeers()
    {
        var selected = (phones.SelectedItem as Peer)?.Key ?? host.ActiveKey;
        var peers = store.Snapshot.Peers;
        if (!phones.Items.Cast<Peer>().SequenceEqual(peers))
        {
            phones.Items.Clear(); phones.Items.AddRange(peers.Cast<object>().ToArray());
            phones.SelectedItem = peers.FirstOrDefault(p => p.Key == selected) ?? peers.FirstOrDefault();
        }
        var active = host.ActiveKey != null;
        connection.Text = host.Connection;
        connection.ForeColor = active ? Pine : Muted;
        disconnect.Enabled = active;
        pause.Enabled = active;
        phones.Enabled = peers.Length > 0;
        emptyPhones.Visible = peers.Length == 0;
        permissions.Enabled = phones.SelectedItem is Peer;
    }
    private void ShowPeer()
    {
        var p = phones.SelectedItem as Peer;
        foreach (var g in grants) g.Value.Checked = p?.Access.HasFlag(g.Key) == true;
        internet.Checked = p?.Internet == true;
        permissions.Enabled = p != null;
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
    private void ChooseFiles()
    {
        using var dialog = new OpenFileDialog { Multiselect = true };
        if (dialog.ShowDialog(this) == DialogResult.OK) Offer(dialog.FileNames);
    }
    private void Offer(string[] paths)
    {
        var p = store.Snapshot.Peers.FirstOrDefault(p => p.Key == host.ActiveKey) ?? phones.SelectedItem as Peer;
        if (p == null || !p.Access.HasFlag(Access.Files)) { Report("Select a paired phone with file permission first"); return; }
        var offers = paths.Where(File.Exists).Select(path => new Offer(p.Key, Path.GetFullPath(path))).ToArray();
        var replaced = offers.Select(o => o.Path).ToHashSet(StringComparer.OrdinalIgnoreCase);
        store.Change(s => s with { Offers = s.Offers.Where(o => o.Key != p.Key || !replaced.Contains(o.Path)).Concat(offers).ToArray() });
        Report($"{offers.Length} file(s) offered to {p.Name}");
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
        BeginInvoke(() => { notice.Text = value; RefreshPeers(); if (value.StartsWith("Paired ")) pairing?.Close(); });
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
