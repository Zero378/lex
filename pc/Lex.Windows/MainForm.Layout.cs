using System.Diagnostics;
using System.Text.Json;
using Lex.Core;

namespace Lex.Windows;

internal sealed partial class MainForm
{
    private static readonly Color Ink = Color.FromArgb(28, 45, 38);
    private static readonly Color Muted = Color.FromArgb(78, 99, 89);
    private static readonly Color Pine = Color.FromArgb(27, 93, 63);
    private static readonly Color Rail = Color.FromArgb(19, 35, 30);
    private static readonly Color Mint = Color.FromArgb(156, 230, 188);
    private static readonly Color Canvas = Color.FromArgb(244, 247, 244);
    private static readonly Color Line = Color.FromArgb(202, 216, 206);

    private readonly Label title = Caption("Devices", 23, true);
    private readonly Label connection = Caption("Disconnected"), notice = Caption("Ready for a local connection.");
    private readonly Label transfer = Caption("No file activity yet."), transferDetail = Caption("");
    private readonly Label receiver = Caption(""), shared = Caption("");
    private readonly Label emptyPhones = Caption("1   Connect both devices to the same Wi-Fi or phone hotspot.\n\n" +
        "2   Select Pair a phone and scan the QR code in Lex on Android.\n\n" +
        "3   Compare the codes and confirm on both devices.");
    private readonly Label selectedPhone = Caption(""), recipient = Caption("", 12, true);
    private readonly CheckBox pauseScreen = new() { Text = "Pause screen sharing for all phones", AutoSize = true };
    private readonly ProgressBar progress = new() { Height = 10, Maximum = 1000, AccessibleName = "File transfer progress" };
    private readonly ComboBox phones = new() { DropDownStyle = ComboBoxStyle.DropDownList, AccessibleName = "Paired phones" };
    private readonly Dictionary<Access, CheckBox> grants = new();
    private readonly CheckBox internet = new() { Text = "Allow internet access for this phone", AutoSize = true };
    private readonly TableLayoutPanel permissions = Section("Phone permissions");
    private readonly TextBox direct = Field("Direct address", "pc.example.org:47832"),
        relay = Field("Relay address", "relay.example.org:443"), secret = Field("Relay registration secret", "");
    private Button disconnect = null!, pause = null!, chooseFiles = null!;

    private void BuildWindow()
    {
        SuspendLayout();
        Text = "Lex · Windows companion";
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Segoe UI", 10);
        BackColor = Canvas; ForeColor = Ink;
        ClientSize = new Size(940, 752); MinimumSize = new Size(680, 480);
        StartPosition = FormStartPosition.CenterScreen;

        var shell = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 3, Margin = Padding.Empty };
        shell.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 196));
        shell.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        shell.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        shell.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        shell.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        Controls.Add(shell);

        var sidebar = new Panel { Dock = DockStyle.Fill, BackColor = Rail, Padding = new Padding(12, 20, 12, 12), Margin = Padding.Empty };
        shell.Controls.Add(sidebar, 0, 0); shell.SetRowSpan(sidebar, 3);
        var nav = Stack();
        var mark = new Panel { Size = new Size(38, 38), Margin = new Padding(4, 6, 0, 0) };
        mark.Paint += (_, e) => {
            var g = e.Graphics;
            g.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            g.ScaleTransform(mark.Width / 38f, mark.Height / 38f);
            using var l = new SolidBrush(Mint);
            g.FillRectangle(l, 2, 2, 7, 34);
            g.FillRectangle(l, 2, 29, 30, 7);
            g.FillPolygon(Brushes.White, new Point[] { new(15, 2), new(33, 15), new(24, 16), new(20, 25) });
        };
        var wordmark = Caption("Lex", 25, true);
        wordmark.ForeColor = Color.White;
        wordmark.Margin = new Padding(7, 0, 0, 0);
        var subtitle = Caption("Windows  ·  v" + Application.ProductVersion.Split('+')[0], 9);
        subtitle.ForeColor = Mint;
        subtitle.Margin = new Padding(9, 0, 0, 28);
        nav.Controls.Add(Row(mark, wordmark));
        nav.Controls.Add(subtitle);
        sidebar.Controls.Add(nav);
        var computer = Stack();
        computer.Dock = DockStyle.Bottom;
        computer.Padding = new Padding(6, 0, 0, 6);
        var pcLabel = Caption("This PC", 9);
        pcLabel.ForeColor = Mint;
        var pcName = Caption(Environment.MachineName, 10, true);
        pcName.ForeColor = Color.White;
        computer.Controls.Add(pcLabel);
        computer.Controls.Add(pcName);
        sidebar.Controls.Add(computer);

        var heading = Stack();
        heading.Padding = new Padding(24, 15, 24, 10);
        title.Margin = Padding.Empty;
        connection.AccessibleName = "Connection status"; connection.ForeColor = Muted;
        connection.Margin = new Padding(1, 6, 0, 4);
        connection.Padding = new Padding(12, 8, 12, 8);
        heading.Controls.Add(title); heading.Controls.Add(connection);
        shell.Controls.Add(heading, 1, 0);
        var workspace = new Panel { Dock = DockStyle.Fill, Margin = Padding.Empty };
        shell.Controls.Add(workspace, 1, 1);

        var devices = AddPage(nav, workspace, "Devices", "\uE772", BuildDevices());
        AddPage(nav, workspace, "Files", "\uE8B7", BuildFiles());
        AddPage(nav, workspace, "Internet access", "\uE774", BuildNetwork());
        AddPage(nav, workspace, "Install guide", "\uE736", BuildInstallGuide());
        devices.Checked = true;

        notice.BackColor = Color.FromArgb(226, 235, 228); notice.ForeColor = Ink;
        notice.AccessibleRole = AccessibleRole.StatusBar; notice.Padding = new Padding(15, 7, 15, 7);
        notice.Margin = Padding.Empty; notice.Dock = DockStyle.Fill; shell.Controls.Add(notice, 1, 2);
        ResumeLayout(true);
    }

    private RadioButton AddPage(TableLayoutPanel nav, Panel workspace, string label, string glyph, TableLayoutPanel body)
    {
        var viewport = new Panel { Dock = DockStyle.Fill, AutoScroll = true, Visible = false,
            Padding = new Padding(24, 2, 24, 12), AccessibleName = label };
        viewport.Controls.Add(body); workspace.Controls.Add(viewport);
        var item = new RadioButton { Text = label, Appearance = Appearance.Button, FlatStyle = FlatStyle.Flat,
            AutoSize = true, Dock = DockStyle.Top, TextAlign = ContentAlignment.MiddleLeft,
            UseVisualStyleBackColor = false, BackColor = Rail, ForeColor = Color.White,
            Margin = new Padding(0, 2, 0, 2), Padding = new Padding(37, 9, 4, 9) };
        item.Paint += (_, e) => {
            using var font = new Font("Segoe MDL2 Assets", 12);
            var bounds = new Rectangle(0, 0, item.Padding.Left, item.Height);
            TextRenderer.DrawText(e.Graphics, glyph, font, bounds, item.Checked ? Color.White : Mint,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPadding);
        };
        item.FlatAppearance.BorderSize = 0;
        item.FlatAppearance.CheckedBackColor = Pine;
        item.FlatAppearance.MouseOverBackColor = Color.FromArgb(48, 85, 68);
        item.CheckedChanged += (_, _) => {
            viewport.Visible = item.Checked;
            if (item.Checked) { viewport.BringToFront(); title.Text = label; }
        };
        nav.Controls.Add(item);
        return item;
    }

    private TableLayoutPanel BuildDevices()
    {
        var page = Stack();
        var devices = Section("Phone connection");
        disconnect = ActionButton("Disconnect session", host.Disconnect);
        devices.Controls.Add(Row(ActionButton("Pair a phone", OpenPairing, primary: true), disconnect));
        emptyPhones.ForeColor = Muted;
        emptyPhones.Margin = new Padding(3, 14, 3, 8);
        devices.Controls.Add(emptyPhones);
        phones.FormattingEnabled = true;
        phones.Format += (_, e) => { if (e.ListItem is Peer p) e.Value = p.Name; };
        phones.SelectedIndexChanged += (_, _) => ShowPeer();
        phones.Dock = DockStyle.Top;
        permissions.Controls.Add(phones);
        selectedPhone.ForeColor = Muted;
        selectedPhone.Margin = new Padding(3, 2, 3, 10);
        permissions.Controls.Add(selectedPhone);
        pauseScreen.CheckedChanged += (_, _) => {
            host.ScreenPaused = pauseScreen.Checked;
            Report(pauseScreen.Checked ? "Screen paused. Other permissions remain active." : "Screen sharing is available to authorized phones.");
        };
        devices.Controls.Add(pauseScreen);
        page.Controls.Add(devices);
        foreach (var (access, label) in new[] { (Access.Input, "Mouse, keyboard and media"), (Access.Files, "Send and retrieve files"),
                     (Access.Clipboard, "Share clipboard"), (Access.Screen, "View screen") })
        {
            grants[access] = new CheckBox { Text = label, AutoSize = true };
            permissions.Controls.Add(grants[access]);
        }
        internet.Margin = new Padding(3, 10, 3, 3); permissions.Controls.Add(internet);
        var revoke = ActionButton("Revoke phone…", Revoke); revoke.ForeColor = Color.FromArgb(139, 56, 50);
        permissions.Controls.Add(Row(ActionButton("Apply permissions", SavePermissions, primary: true), revoke));
        page.Controls.Add(permissions);
        return page;
    }

    private TableLayoutPanel BuildFiles()
    {
        var page = Stack();
        var send = Section("Send to phone");
        recipient.ForeColor = Pine;
        send.Controls.Add(recipient);
        send.Controls.Add(Caption("Drag files into Lex or choose them below. The phone can collect them when connected."));
        chooseFiles = ActionButton("Choose files…", ChooseFiles, primary: true);
        send.Controls.Add(Row(chooseFiles));
        page.Controls.Add(send);

        var activity = Section("Transfer activity");
        activity.Controls.Add(transfer); progress.Dock = DockStyle.Top; activity.Controls.Add(progress);
        transferDetail.ForeColor = Muted; activity.Controls.Add(transferDetail);
        pause = ActionButton("Pause active transfers", () => { host.PauseTransfers(); Report("Transfers paused. Resume from the phone."); });
        activity.Controls.Add(Row(pause)); page.Controls.Add(activity);

        var receive = Section("Receive on this PC");
        receive.Controls.Add(receiver);
        receive.Controls.Add(Row(ActionButton("Open folder", OpenReceiveFolder), ActionButton("Choose receive folder…", () => SelectFolder(true))));
        page.Controls.Add(receive);
        var retrieve = Section("Available for retrieval");
        retrieve.Controls.Add(shared);
        retrieve.Controls.Add(Row(ActionButton("Choose shared folder…", () => SelectFolder(false)), ActionButton("Stop sharing folder", () => {
            store.Change(s => s with { ShareDir = "" }); host.Disconnect(); RefreshFolders();
        })));
        page.Controls.Add(retrieve); return page;
    }

    private TableLayoutPanel BuildNetwork()
    {
        var page = Stack();
        var routes = Section("Internet routes");
        routes.Controls.Add(Caption("Direct address and public port")); routes.Controls.Add(direct); direct.Text = store.Snapshot.Direct;
        routes.Controls.Add(Caption("Relay address and TLS port")); routes.Controls.Add(relay); relay.Text = store.Snapshot.Relay;
        routes.Controls.Add(Caption("Relay registration secret")); secret.UseSystemPasswordChar = true;
        routes.Controls.Add(secret); secret.Text = store.Snapshot.RelaySecret;
        routes.Controls.Add(Row(ActionButton("Save routes", SaveRoutes, primary: true)));
        var instructions = Caption("Enable internet access for the phone in Devices, then connect it locally once to sync its routes.");
        instructions.ForeColor = Muted; routes.Controls.Add(instructions); page.Controls.Add(routes);
        return page;
    }

    private TableLayoutPanel BuildInstallGuide()
    {
        var page = Stack();
        using var stream = typeof(MainForm).Assembly.GetManifestResourceStream("Lex.InstallGuide.json")
            ?? throw new InvalidDataException("Missing installation guide");
        using var guide = JsonDocument.Parse(stream);
        foreach (var platform in guide.RootElement.GetProperty("platforms").EnumerateArray())
        {
            var section = Section(platform.GetProperty("heading").GetString()!);
            section.Controls.Add(Caption(platform.GetProperty("instructions").GetString()!));
            section.Controls.Add(Row(WebButton(platform.GetProperty("label").GetString()!, platform.GetProperty("url").GetString()!)));
            page.Controls.Add(section);
        }
        var pairing = Section("Pair your devices");
        pairing.Controls.Add(Caption(guide.RootElement.GetProperty("pairing").GetString()!));
        pairing.Controls.Add(Row(WebButton("Full guide on GitHub", guide.RootElement.GetProperty("guideUrl").GetString()!)));
        page.Controls.Add(pairing);
        page.Controls.Add(Row(ActionButton("Video codec license", () => {
            using var stream = typeof(MainForm).Assembly.GetManifestResourceStream("Lex.VideoLicense.txt")!;
            using var reader = new StreamReader(stream);
            using var dlg = Dialog("libvpx · WebM Project", new(560, 540), out var body);
            body.Controls.Add(Caption(reader.ReadToEnd()));
            dlg.ShowDialog(this);
        })));
        return page;
    }

    private static TableLayoutPanel Stack()
    {
        var panel = new TableLayoutPanel { Dock = DockStyle.Top, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink,
            GrowStyle = TableLayoutPanelGrowStyle.AddRows, ColumnCount = 1, Margin = Padding.Empty };
        panel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        return panel;
    }
    private static TableLayoutPanel Section(string heading)
    {
        var panel = Stack();
        panel.BackColor = Color.White; panel.Padding = new Padding(18, 12, 18, 14);
        panel.Margin = new Padding(0, 0, 0, 10);
        var label = Caption(heading, 13, true); label.Margin = new Padding(3, 2, 3, 7);
        panel.Controls.Add(label); return panel;
    }
    private Form Dialog(string text, Size size, out TableLayoutPanel body)
    {
        var dlg = new Form { Text = text, Font = Font, AutoScaleDimensions = new SizeF(96, 96),
            AutoScaleMode = AutoScaleMode.Dpi, ClientSize = size, BackColor = Color.White, ForeColor = Ink,
            StartPosition = FormStartPosition.CenterParent, MinimizeBox = false, MaximizeBox = false };
        var viewport = new Panel { Dock = DockStyle.Fill, AutoScroll = true, Padding = new Padding(18) };
        body = Stack(); viewport.Controls.Add(body); dlg.Controls.Add(viewport); return dlg;
    }
    private static Label Caption(string text, int size = 10, bool bold = false) => new() {
        Text = text, AutoSize = true, Dock = DockStyle.Top, UseMnemonic = false,
        Font = new Font("Segoe UI", size, bold ? FontStyle.Bold : FontStyle.Regular),
        ForeColor = Ink, Margin = new Padding(3, 3, 3, 4)
    };
    private static TextBox Field(string name, string placeholder) => new() {
        AccessibleName = name, PlaceholderText = placeholder, Dock = DockStyle.Top, Margin = new Padding(3, 0, 3, 9)
    };
    private static Button ActionButton(string text, Action click, bool primary = false)
    {
        var b = new Button { Text = text, UseVisualStyleBackColor = false, AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink, FlatStyle = FlatStyle.Flat, UseMnemonic = false,
            ForeColor = primary ? Color.White : Ink, BackColor = primary ? Pine : Color.White,
            Padding = new Padding(9, 4, 9, 4), Margin = new Padding(0, 2, 7, 2) };
        b.FlatAppearance.BorderColor = primary ? Pine : Line;
        b.FlatAppearance.MouseOverBackColor = primary ? Color.FromArgb(35, 112, 76) : Color.FromArgb(234, 245, 238);
        b.FlatAppearance.MouseDownBackColor = primary ? Rail : Color.FromArgb(223, 237, 227);
        b.Click += (_, _) => { try { click(); } catch (Exception ex) { MessageBox.Show(b.FindForm(), ex.Message, "Lex"); } };
        return b;
    }
    private static Button WebButton(string text, string url) =>
        ActionButton(text, () => Process.Start(new ProcessStartInfo(url) { UseShellExecute = true })?.Dispose());
    private static FlowLayoutPanel Row(params Control[] controls)
    {
        var row = new FlowLayoutPanel { AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Dock = DockStyle.Top,
            WrapContents = true, Margin = new Padding(3, 3, 0, 3) };
        row.Controls.AddRange(controls); return row;
    }
}
