using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using Lex.Core;

namespace Lex.Windows;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        using var single = new Mutex(true, @"Local\Lex.Desktop", out bool owner);
        const string restore = @"Local\Lex.Restore";
        if (!owner)
        {
            if (EventWaitHandle.TryOpenExisting(restore, out var signal)) { using (signal) signal.Set(); }
            else MessageBox.Show("Lex is already running in this Windows session.", "Lex");
            return;
        }
        try
        {
            var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Lex");
            Directory.CreateDirectory(dir);
            string certFile = Path.Combine(dir, "identity.bin"), settingsFile = Path.Combine(dir, "settings.bin");
            if (!File.Exists(certFile))
            {
                using var created = Wire.NewCertificate();
                WritePrivate(certFile, created.Export(X509ContentType.Pfx));
            }
            // Schannel needs a named key container for server authentication.
            using var cert = X509CertificateLoader.LoadPkcs12(ReadPrivate(certFile), null, X509KeyStorageFlags.UserKeySet);
            var settings = File.Exists(settingsFile)
                ? JsonSerializer.Deserialize<Settings>(ReadPrivate(settingsFile), Wire.Json) ?? throw new InvalidDataException("Invalid settings")
                : new Settings { ReceiveDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "Lex") };
            var store = new Store(settings, s => WritePrivate(settingsFile, JsonSerializer.SerializeToUtf8Bytes(s, Wire.Json)));
            using var window = new MainForm(cert, store);
            using var wake = new EventWaitHandle(false, EventResetMode.AutoReset, restore);
            var listener = ThreadPool.RegisterWaitForSingleObject(wake, (_, _) => {
                try { window.BeginInvoke(window.RestoreWindow); }
                catch (InvalidOperationException) { /* Window closed. */ }
            }, null, Timeout.Infinite, false);
            try { Application.Run(window); }
            finally { listener.Unregister(null); }
        }
        catch (Exception ex) { MessageBox.Show(ex.Message, "Lex could not start", MessageBoxButtons.OK, MessageBoxIcon.Error); }
    }

    private static byte[] ReadPrivate(string path) =>
        ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser);
    private static void WritePrivate(string path, byte[] data)
    {
        File.WriteAllBytes(path + ".tmp", ProtectedData.Protect(data, null, DataProtectionScope.CurrentUser));
        File.Move(path + ".tmp", path, true);
    }
}
