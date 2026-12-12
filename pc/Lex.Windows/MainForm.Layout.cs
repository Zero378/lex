using System.Diagnostics;
using System.Text.Json;
using Lex.Core;

namespace Lex.Windows;

internal sealed partial class MainForm
{
    private static readonly Color Ink = Color.FromArgb(28, 45, 38);
    private static readonly Color Muted = Color.FromArgb(78, 99, 89);
    private static readonly Color Pine = Color.FromArgb(27, 93, 63);
    private static readonly Color Rail = Color.FromArgb(24, 45, 38);
    private static readonly Color Canvas = Color.FromArgb(244, 247, 244);
    private static readonly Color Line = Color.FromArgb(202, 216, 206);

    private readonly Label title = Caption("Devices", 23, true);
    private readonly Label connection = Caption("Disconnected"), notice = Caption("Ready for a local connection.");
    private readonly Label transfer = Caption("No file activity yet."), transferDetail = Caption("");
    private readonly Label receiver = Caption(""), shared = Caption("");
    private readonly Label emptyPhones = Caption("Pair a phone on the same Wi-Fi network or phone hotspot to start.");
    private readonly ProgressBar progress = new() { Height = 10, Maximum = 1000, AccessibleName = "File transfer progress" };
    private readonly ComboBox phones = new() { DropDownStyle = ComboBoxStyle.DropDownList, AccessibleName = "Paired phones" };
    private readonly Dictionary<Access, CheckBox> grants = new();
    private readonly CheckBox internet = new() { Text = "Allow internet access for this phone", AutoSize = true };
    private readonly TableLayoutPanel permissions = Section("Phone permissions");
    private readonly TextBox direct = Field("Direct address", "pc.example.org:47832"),
        relay = Field("Relay address", "relay.example.org:443"), secret = Field("Relay registration secret", "");
    private Button disconnect = null!, pause = null!;

    private void BuildWindow()
    {
        SuspendLayout();
        Text = "Lex · Windows companion";
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Segoe UI", 10);
        BackColor = Canvas; ForeColor = Ink;
        ClientSize = new Size(860, 676); MinimumSize = new Size(640, 476);
        StartPosition = FormStartPosition.CenterScreen;

        var shell = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 3, Margin = Padding.Empty };
        shell.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 158));
        shell.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        shell.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        shell.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        shell.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        Controls.Add(shell);

        var sidebar = new Panel { Dock = DockStyle.Fill, BackColor = Rail, Padding = new Padding(12, 20, 12, 12), Margin = Padding.Empty };
        shell.Controls.Add(sidebar, 0, 0); shell.SetRowSpan(sidebar, 3);
        var nav = Stack();
        var wordmark = Caption("Lex", 26, true); wordmark.ForeColor = Color.White;
        wordmark.Margin = new Padding(9, 0, 0, 0);
        var subtitle = Caption("Windows companion", 9); subtitle.ForeColor = Color.FromArgb(192, 216, 201);
        subtitle.Margin = new Padding(10, 0, 0, 26);
        nav.Controls.Add(wordmark); nav.Controls.Add(subtitle); sidebar.Controls.Add(nav);

        var heading = Stack();
        heading.Padding = new Padding(24, 15, 24, 10);
        title.Margin = Padding.Empty;
        connection.AccessibleName = "Connection status"; connection.ForeColor = Muted;
        connection.Margin = new Padding(1, 2, 0, 1);
        heading.Controls.Add(title); heading.Controls.Add(connection);
        shell.Controls.Add(heading, 1, 0);
        var workspace = new Panel { Dock = DockStyle.Fill, Margin = Padding.Empty };
        shell.Controls.Add(workspace, 1, 1);

        var devices = AddPage(nav, workspace, "Devices", BuildDevices());
        AddPage(nav, workspace, "Files", BuildFiles());
        AddPage(nav, workspace, "Internet access", BuildNetwork());
        AddPage(nav, workspace, "Install guide", BuildInstallGuide());
        devices.Checked = true;

        notice.BackColor = Color.FromArgb(226, 235, 228); notice.ForeColor = Ink;
        notice.AccessibleRole = AccessibleRole.StatusBar; notice.Padding = new Padding(15, 7, 15, 7);
        notice.Margin = Padding.Empty; notice.Dock = DockStyle.Fill; shell.Controls.Add(notice, 1, 2);
        ResumeLayout(true);
    }

    private RadioButton AddPage(TableLayoutPanel nav, Panel workspace, string label, TableLayoutPanel body)
    {
        var viewport = new Panel { Dock = DockStyle.Fill, AutoScroll = true, Visible = false,
            Padding = new Padding(24, 2, 24, 12), AccessibleName = label };
        viewport.Controls.Add(body); workspace.Controls.Add(viewport);
        var item = new RadioButton { Text = label, Appearance = Appearance.Button, FlatStyle = FlatStyle.Flat,
            AutoSize = true, Dock = DockStyle.Top, TextAlign = ContentAlignment.MiddleLeft,
            UseVisualStyleBackColor = false, BackColor = Rail, ForeColor = Color.White,
            Margin = new Padding(0, 2, 0, 2), Padding = new Padding(9, 6, 5, 6) };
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
        var devices = Section("Paired phones");
        disconnect = ActionButton("Disconnect session", host.Disconnect);
        devices.Controls.Add(Row(ActionButton("Pair a phone", OpenPairing, primary: true), disconnect));
        emptyPhones.ForeColor = Muted; devices.Controls.Add(emptyPhones);
        phones.FormattingEnabled = true;
        phones.Format += (_, e) => { if (e.ListItem is Peer p) e.Value = p.Name; };
        phones.SelectedIndexChanged += (_, _) => ShowPeer();
        phones.Dock = DockStyle.Top; devices.Controls.Add(phones);
        var pauseScreen = new CheckBox { Text = "Pause screen sharing for all phones", AutoSize = true };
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
        send.Controls.Add(Caption("Drop files here to send them to the connected or selected phone."));
        send.Controls.Add(Row(ActionButton("Choose files…", ChooseFiles, primary: true)));
        page.Controls.Add(send);

        var activity = Section("Transfer activity");
        activity.Controls.Add(transfer); progress.Dock = DockStyle.Top; activity.Controls.Add(progress);
        transferDetail.ForeColor = Muted; activity.Controls.Add(transferDetail);
        pause = ActionButton("Pause active transfers", () => { host.PauseTransfers(); Report("Transfers paused. Resume from the phone."); });
        activity.Controls.Add(Row(pause)); page.Controls.Add(activity);

        var receive = Section("Receive on this PC");
        receive.Controls.Add(receiver);
        receive.Controls.Add(Row(ActionButton("Choose receive folder…", () => SelectFolder(true))));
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

    private static TableLayoutPanel BuildInstallGuide()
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
        page.Controls.Add(pairing); return page;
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
        panel.BackColor = Color.White; panel.Padding = new Padding(14, 10, 14, 12);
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
