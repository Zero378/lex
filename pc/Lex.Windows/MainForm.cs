using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Lex.Core;
using QRCoder;

namespace Lex.Windows;

internal sealed class MainForm : Form
{
    private readonly Store store;
    private readonly Host host;
    private readonly CancellationTokenSource life = new();
    private CancellationTokenSource relayLife;
    private readonly Label connection = Caption("", 15), notice = Caption("Ready for a local connection.");
    private readonly Label transfer = Caption(""), receiver = Caption(""), shared = Caption("");
    private readonly ProgressBar progress = new() { Width = 440, Height = 12, Maximum = 1000 };
    private readonly ComboBox phones = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 360 };
    private readonly Dictionary<Access, CheckBox> grants = new();
    private readonly CheckBox internet = new() { Text = "Allow internet access for this phone", AutoSize = true };
    private readonly TextBox direct = Field(), relay = Field(), secret = Field();
    private Form? pairing;

    public MainForm(X509Certificate2 certificate, Store store)
    {
        this.store = store;
        host = new Host(certificate, store, new WindowsDesktop(this));
        relayLife = CancellationTokenSource.CreateLinkedTokenSource(life.Token);
        Text = "Lex · Windows companion";
        Size = new(690, 630); MinimumSize = new(540, 500);
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Segoe UI", 10);
        AllowDrop = true;
        var header = new FlowLayoutPanel { Dock = DockStyle.Top, Height = 82, Padding = new(18, 9, 4, 4),
            BackColor = Color.FromArgb(26, 44, 40), ForeColor = Color.White, FlowDirection = FlowDirection.TopDown };
        header.Controls.Add(Caption("Lex", 20, true)); header.Controls.Add(connection);
        var tabs = new TabControl { Dock = DockStyle.Fill };
        var devices = Page(tabs, "Devices");
        devices.Controls.Add(Row(ActionButton("Pair a phone", OpenPairing), ActionButton("Disconnect session", host.Disconnect)));
        devices.Controls.Add(Caption("Paired phones", 13, true));
        devices.Controls.Add(phones);
        phones.Format += (_, e) => { if (e.ListItem is Peer p) e.Value = p.Name; };
        phones.FormattingEnabled = true;
        phones.SelectedIndexChanged += (_, _) => ShowPeer();
        foreach (var (access, label) in new[] { (Access.Input, "Mouse, keyboard and media"), (Access.Files, "Send and retrieve files"),
                     (Access.Clipboard, "Share clipboard"), (Access.Screen, "View screen") })
        {
            grants[access] = new CheckBox { Text = label, AutoSize = true };
            devices.Controls.Add(grants[access]);
        }
        devices.Controls.Add(internet);
        devices.Controls.Add(Row(ActionButton("Apply permissions", SavePermissions), ActionButton("Revoke phone…", Revoke)));

        var files = Page(tabs, "Files");
        files.Controls.Add(Caption("Send to phone", 14, true));
        files.Controls.Add(Caption("Drop files in this window to send them to the connected or selected phone."));
        files.Controls.Add(ActionButton("Choose files…", ChooseFiles));
        files.Controls.Add(Caption("Receive on this PC", 12, true));
        files.Controls.Add(receiver); files.Controls.Add(ActionButton("Choose receive folder…", () => SelectFolder(true)));
        files.Controls.Add(Caption("Available for retrieval", 12, true));
        files.Controls.Add(shared);
        files.Controls.Add(Row(ActionButton("Choose shared folder…", () => SelectFolder(false)), ActionButton("Stop sharing folder", () => {
            store.Change(s => s with { ShareDir = "" }); host.Disconnect(); RefreshFolders();
        })));
        files.Controls.Add(transfer); files.Controls.Add(progress);
        files.Controls.Add(ActionButton("Pause active transfers", () => { host.PauseTransfers(); Report("Transfers paused. Resume from the phone."); }));
        DragEnter += (_, e) => e.Effect = e.Data?.GetDataPresent(DataFormats.FileDrop) == true ? DragDropEffects.Copy : DragDropEffects.None;
        DragDrop += (_, e) => { if (e.Data?.GetData(DataFormats.FileDrop) is string[] paths) Offer(paths); };

        var network = Page(tabs, "Internet access");
        network.Controls.Add(Caption("Internet routes", 14, true));
        network.Controls.Add(Caption("Direct address and public port (for example, pc.example.org:47832)"));
        network.Controls.Add(direct); direct.Text = store.Snapshot.Direct;
        network.Controls.Add(Caption("Relay address and TLS port")); network.Controls.Add(relay); relay.Text = store.Snapshot.Relay;
        network.Controls.Add(Caption("Relay registration secret")); secret.UseSystemPasswordChar = true;
        network.Controls.Add(secret); secret.Text = store.Snapshot.RelaySecret;
        network.Controls.Add(ActionButton("Save routes", SaveRoutes));
        network.Controls.Add(Caption("Enable internet access in Devices. Connect the phone locally once to sync its routes."));
        notice.Dock = DockStyle.Bottom; notice.AutoSize = false; notice.Height = 36; notice.Padding = new(10, 6, 2, 2);
        Controls.Add(tabs); Controls.Add(header); Controls.Add(notice);
        Shown += (_, _) => {
            RefreshPeers(); RefreshFolders();
            Launch(() => Network.Listen(host, Wire.LanPort, Route.Local, life.Token), "Local listener");
            Launch(() => Network.Listen(host, Wire.DirectPort, Route.Direct, life.Token), "Internet listener");
            Launch(() => Network.Discover(host.Pin, life.Token), "Discovery");
            StartRelay();
        };
        FormClosing += (_, _) => { host.Disconnect(); life.Cancel(); };
    }

    private static Label Caption(string text, int size = 10, bool bold = false) => new() {
        Text = text, AutoSize = true, MaximumSize = new(575, 0), Font = new Font("Segoe UI", size, bold ? FontStyle.Bold : FontStyle.Regular),
        Margin = new(4, 5, 4, 3)
    };
    private static TextBox Field() => new() { Width = 400 };
    private static Button ActionButton(string text, Action click)
    {
        var b = new Button { Text = text, AutoSize = true, Padding = new(5, 1, 5, 1) };
        b.Click += (_, _) => { try { click(); } catch (Exception ex) { MessageBox.Show(ex.Message, "Lex"); } };
        return b;
    }
    private static FlowLayoutPanel Row(params Control[] controls)
    {
        var row = new FlowLayoutPanel { AutoSize = true, WrapContents = true };
        row.Controls.AddRange(controls); return row;
    }
    private static FlowLayoutPanel Page(TabControl tabs, string text)
    {
        var tab = new TabPage(text);
        var panel = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false,
            AutoScroll = true, Padding = new(14) };
        tab.Controls.Add(panel); tabs.TabPages.Add(tab); return panel;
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
        var qr = new PictureBox { Width = 310, Height = 310, Image = new Bitmap(src), SizeMode = PictureBoxSizeMode.Zoom };
        var dlg = new Form { Text = "Pair a phone", ClientSize = new(450, 440), StartPosition = FormStartPosition.CenterParent };
        var body = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoScroll = true, Padding = new(10) };
        body.Controls.Add(Caption(Environment.MachineName, 16, true)); body.Controls.Add(qr);
        body.Controls.Add(Caption("Scan with Lex, or enter " + string.Join(" or ", addresses) + "."));
        body.Controls.Add(Caption("Pairing is open for two minutes."));
        dlg.Controls.Add(body);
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
            var dlg = new Form { Text = "Confirm pairing", ClientSize = new(420, 178), StartPosition = FormStartPosition.CenterParent };
            var panel = new FlowLayoutPanel { Dock = DockStyle.Fill, Padding = new(12), FlowDirection = FlowDirection.TopDown };
            panel.Controls.Add(Caption("Compare this code on " + name)); panel.Controls.Add(Caption(code, 22, true));
            panel.Controls.Add(Row(ActionButton("Codes match", () => { result.TrySetResult(true); dlg.Close(); }),
                ActionButton("Decline", () => dlg.Close())));
            dlg.Controls.Add(panel);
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
        connection.Text = host.Connection;
    }
    private void ShowPeer()
    {
        var p = phones.SelectedItem as Peer;
        foreach (var g in grants) g.Value.Checked = p?.Access.HasFlag(g.Key) == true;
        internet.Checked = p?.Internet == true;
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
    public void ReportProgress(string name, long bytes, long total)
    {
        if (IsDisposed || !IsHandleCreated) return;
        BeginInvoke(() => {
            transfer.Text = $"{name}   {bytes / 1048576d:N1} / {total / 1048576d:N1} MiB";
            progress.Value = total == 0 ? 1000 : (int)Math.Clamp(bytes * 1000d / total, 0, 1000);
        });
    }
}
