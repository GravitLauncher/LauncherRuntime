using System.Diagnostics;
using System.IO.Compression;
using System.Net.Http;
using System.Net;
using System.Security.Cryptography;
using System.Web.Script.Serialization;
using System.Collections.Generic;
using System.Linq;
using System.IO;
using System.Threading.Tasks;
using System.Threading;
using System.Windows.Forms;
using System.Drawing;
using System;
using Microsoft.Win32;
using System.Text.RegularExpressions;
using System.Runtime.InteropServices;

namespace AvroraSetup;

internal static class Program
{
    [STAThread]
    static void Main()
    {
        ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        // Prevent two bootstrap windows from installing the same files at once.
        using var mutex = new Mutex(false, @"Local\AVRORA.Bootstrap.v3");
        bool acquired;
        try { acquired = mutex.WaitOne(0); }
        catch (AbandonedMutexException) { acquired = true; }
        if (!acquired) return;
        try { Application.Run(new SetupForm()); }
        finally { mutex.ReleaseMutex(); }
    }
}

internal sealed class SetupForm : Form
{
    private const string Release = "https://github.com/MoiseiSCX/AVRORA-Launcher/releases/download/preview-installer-v3/";
    private const string BundleName = "AVRORA-launcher-win-x64.zip";
    private const string JavaApi = "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=x64&image_type=jre&os=windows&vendor=eclipse";
    private const string MainClass = "pro.gravit.launcher.gui.preview.PreviewLauncher";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(30) };
    private static readonly HttpClient MetadataHttp = new() { Timeout = TimeSpan.FromSeconds(15) };
    private readonly ProgressBarSurface progress = new() { Dock = DockStyle.Fill };
    private readonly Label status = new() { Text = "Подготовка…", Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleCenter };
    private readonly CancellationTokenSource cancellation = new();
    private bool busy;

    public SetupForm()
    {
        Text = "Установка";
        ShowIcon = false;
        ClientSize = new Size(440, 138);
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        Font = new Font("Segoe UI", 10);
        BackColor = Color.FromArgb(16, 16, 16);
        ForeColor = Color.FromArgb(216, 209, 194);
        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(22, 12, 22, 16), ColumnCount = 1, RowCount = 3 };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 52));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 14));
        // Use the identical transparent PNG as the JavaFX launcher, embedded in this EXE.
        var logo = new PictureBox { Size = new Size(205, 43), Anchor = AnchorStyles.None, SizeMode = PictureBoxSizeMode.Zoom, Margin = Padding.Empty };
        using (var stream = typeof(SetupForm).Assembly.GetManifestResourceStream("AVRORA.wordmark.png"))
        {
            if (stream == null) throw new InvalidOperationException("AVRORA wordmark resource missing.");
            using var original = Image.FromStream(stream);
            logo.Image = new Bitmap(original);
        }
        logo.Disposed += (_, _) => logo.Image?.Dispose();
        layout.Controls.Add(logo, 0, 0);
        layout.Controls.Add(status, 0, 1);
        layout.Controls.Add(progress, 0, 2);
        Controls.Add(layout);
        Shown += async (_, _) => await InstallAsync();
        FormClosing += (_, e) => {
            if (busy) {
                e.Cancel = true;
                cancellation.Cancel();
                status.Text = "Отмена…";
            }
        };
    }

    private sealed class ProgressBarSurface : Control
    {
        private int value;
        public int Value {
            get => value;
            set { this.value = Math.Max(0, Math.Min(100, value)); Invalidate(); }
        }
        public ProgressBarSurface() { DoubleBuffered = true; }
        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            e.Graphics.Clear(Color.FromArgb(49, 37, 27));
            using var brush = new SolidBrush(Color.FromArgb(201, 106, 27));
            using var pen = new Pen(Color.FromArgb(118, 81, 42));
            e.Graphics.FillRectangle(brush, 0, 0, Width * value / 100, Height);
            if (Width > 0 && Height > 0) e.Graphics.DrawRectangle(pen, 0, 0, Width - 1, Height - 1);
        }
    }

    private async Task InstallAsync()
    {
        if (busy) return;
        busy = true;
        var token = cancellation.Token;
        string? work = null;
        bool installed = false;
        try
        {
            if (!Environment.Is64BitOperatingSystem || !Environment.Is64BitProcess) throw new InvalidOperationException("Поддерживается Windows x64.");
            // No admin rights, no drive selection, no writes into the game directory.
            string root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AVRORA");
            string target = Path.Combine(root, "Launcher");
            string cache = Path.Combine(root, "runtimes");
            string parent = root;
            string manifest = Path.Combine(target, ".avrora-files");
            if (Directory.Exists(target) && Directory.EnumerateFileSystemEntries(target).Any() && !File.Exists(manifest) && !File.Exists(Path.Combine(target, ".avrora-owned")))
            {
                // Preserve unknown/legacy files rather than overwriting them.
                target = Path.Combine(root, "Launcher-v3");
                manifest = Path.Combine(target, ".avrora-files");
                if (Directory.Exists(target) && Directory.EnumerateFileSystemEntries(target).Any() && !File.Exists(manifest) && !File.Exists(Path.Combine(target, ".avrora-owned")))
                    throw new IOException("Папка AVRORA занята неизвестными файлами. Освободите Launcher-v3 в LocalAppData.");
            }
            Directory.CreateDirectory(parent);
            work = Path.Combine(parent, ".avrora-setup-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(work);
            string staging = Path.Combine(work, "app");
            Directory.CreateDirectory(staging);
            status.Text = File.Exists(manifest) ? "Проверка…" : "Установка…";
            string? javaHome = await Task.Run(() => FindJava(cache), token);
            token.ThrowIfCancellationRequested();
            if (javaHome == null)
            {
                var json = new JavaScriptSerializer { MaxJsonLength = 4000000 };
                var assets = json.DeserializeObject(await GetMetadataAsync(JavaApi, token)) as object[];
                if (assets == null || assets.Length == 0) throw new IOException("Java 25 недоступна.");
                var asset = (Dictionary<string, object>)assets[0];
                var binary = (Dictionary<string, object>)asset["binary"];
                var pkg = (Dictionary<string, object>)binary["package"];
                string javaZip = Path.Combine(work, "java.zip");
                await DownloadAsync((string)pkg["link"], javaZip, (string)pkg["checksum"], 0, 60, token);
                javaHome = await Task.Run(() => InstallJava(javaZip, cache), token);
            }
            progress.Value = 60;
            string bundleHash;
            try {
                bundleHash = (await GetMetadataAsync(Release + BundleName + ".sha256", token)).Trim().Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries)[0];
                if (bundleHash.Length != 64 || !bundleHash.All(Uri.IsHexDigit)) throw new IOException("Некорректная контрольная сумма AVRORA.");
            } catch (Exception ex) when (!token.IsCancellationRequested && (ex is HttpRequestException || ex is TaskCanceledException)) {
                // A verified, previously installed client may start offline.
                if (!File.Exists(manifest)) throw;
                bundleHash = File.ReadLines(manifest).FirstOrDefault() ?? "";
                if (!await Task.Run(() => IsCurrent(target, bundleHash), token)) throw;
            }
            bool current = await Task.Run(() => IsCurrent(target, bundleHash), token);
            if (!current)
            {
                string bundleZip = Path.Combine(work, "launcher.zip");
                status.Text = File.Exists(manifest) ? "Обновление…" : "Установка…";
                await DownloadAsync(Release + BundleName, bundleZip, bundleHash, 60, 90, token);
                await Task.Run(() => {
                    ExtractSafe(bundleZip, staging);
                    if (!File.Exists(Path.Combine(staging, "runtime", "scenes", "login", "login.fxml")) ||
                        !File.Exists(Path.Combine(staging, "lib", "AVRORA-preview.jar")))
                        throw new IOException("Неполная сборка лаунчера.");
                    var entries = Directory.EnumerateFiles(staging, "*", SearchOption.AllDirectories)
                        .Select(file => HashFile(file) + " " + file.Substring(staging.Length + 1)).ToArray();
                    File.WriteAllLines(Path.Combine(staging, ".avrora-files"), new[] { bundleHash }.Concat(entries));
                    Directory.CreateDirectory(target);
                    File.WriteAllText(Path.Combine(target, ".avrora-owned"), "AVRORA bootstrap v3");
                    // Only replace files belonging to this distribution. Other data is untouched.
                    foreach (string file in Directory.EnumerateFiles(staging, "*", SearchOption.AllDirectories))
                    {
                        token.ThrowIfCancellationRequested();
                        if (Path.GetFileName(file) == ".avrora-files") continue;
                        string dest = Path.Combine(target, file.Substring(staging.Length + 1));
                        Directory.CreateDirectory(Path.GetDirectoryName(dest)!);
                        if (!File.Exists(dest) || !HashFile(dest).Equals(HashFile(file), StringComparison.OrdinalIgnoreCase))
                            File.Copy(file, dest, true);
                    }
                    File.Copy(Path.Combine(staging, ".avrora-files"), manifest, true);
                }, token);
            }
            token.ThrowIfCancellationRequested();
            installed = true; progress.Value = 100;
            string javaw = Path.Combine(javaHome!, "bin", "javaw.exe");
            // Use only the JARs in the verified distribution, not stale jars left by older builds.
            string classpath = string.Join(";", File.ReadLines(manifest).Skip(1)
                .Select(line => line.Substring(65)).Where(file => file.StartsWith("lib\\", StringComparison.OrdinalIgnoreCase) && file.EndsWith(".jar", StringComparison.OrdinalIgnoreCase)));
            if (classpath.Length == 0) throw new IOException("Библиотеки AVRORA отсутствуют.");
            string arguments = "-cp \"" + classpath + "\" " + MainClass;
            string bootstrap = Path.Combine(root, "AVRORA.exe");
            string running = Path.GetFullPath(Application.ExecutablePath);
            if (!running.Equals(bootstrap, StringComparison.OrdinalIgnoreCase))
            {
                // Keep a permanent entry point. Desktop launches must always check for updates.
                if (!File.Exists(bootstrap) || !HashFile(running).Equals(HashFile(bootstrap), StringComparison.OrdinalIgnoreCase))
                {
                    string temporary = Path.Combine(root, "AVRORA-" + Guid.NewGuid().ToString("N") + ".tmp");
                    try {
                        File.Copy(running, temporary);
                        if (File.Exists(bootstrap)) File.Replace(temporary, bootstrap, null);
                        else File.Move(temporary, bootstrap);
                    } finally { if (File.Exists(temporary)) File.Delete(temporary); }
                }
            }
            try { CreateShortcut(target, bootstrap); }
            catch (Exception ex) { Debug.WriteLine("Shortcut: " + ex.Message); }
            status.Text = "Запуск…";
            using (var process = Process.Start(new ProcessStartInfo(javaw, arguments) { WorkingDirectory = target, UseShellExecute = false }))
            {
                if (process == null) throw new IOException("Не удалось запустить AVRORA.");
                // Catch immediately failing launches without a success dialog or a lingering installer.
                await Task.Delay(700);
                if (process.HasExited) throw new IOException("AVRORA завершился при запуске. Код: " + process.ExitCode);
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested)
        {
            // Cancel without a dialog; a later run repairs any incomplete files.
        }
        catch (Exception ex)
        {
            status.Text = installed ? "Установка завершена; ошибка запуска." : "Установка не завершена.";
            MessageBox.Show(this, ex.Message, "AVRORA", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            if (work != null) { try { Directory.Delete(work, true); } catch { } }
            busy = false;
            Close();
        }
    }

    private static bool Overlaps(string a, string b)
    {
        a = Path.GetFullPath(a).TrimEnd('\\') + "\\";
        b = Path.GetFullPath(b).TrimEnd('\\') + "\\";
        return a.StartsWith(b, StringComparison.OrdinalIgnoreCase) || b.StartsWith(a, StringComparison.OrdinalIgnoreCase);
    }

    private static string HashFile(string file)
    {
        using var sha = SHA256.Create();
        using var stream = File.OpenRead(file);
        return BitConverter.ToString(sha.ComputeHash(stream)).Replace("-", "").ToLowerInvariant();
    }

    private static bool IsCurrent(string target, string expected)
    {
        try {
            if (expected.Length != 64 || !expected.All(Uri.IsHexDigit)) return false;
            var lines = File.ReadAllLines(Path.Combine(target, ".avrora-files"));
            if (lines.Length < 3 || !lines[0].Equals(expected, StringComparison.OrdinalIgnoreCase)) return false;
            string prefix = target.TrimEnd('\\') + "\\";
            foreach (var line in lines.Skip(1))
            {
                if (line.Length < 66) return false;
                string file = Path.GetFullPath(Path.Combine(target, line.Substring(65)));
                if (!file.StartsWith(prefix, StringComparison.OrdinalIgnoreCase) || !File.Exists(file) ||
                    !HashFile(file).Equals(line.Substring(0, 64), StringComparison.OrdinalIgnoreCase)) return false;
            }
            return File.Exists(Path.Combine(target, "lib", "AVRORA-preview.jar")) &&
                   File.Exists(Path.Combine(target, "runtime", "scenes", "login", "login.fxml"));
        } catch { return false; }
    }

    private static bool IsJava25(string home)
    {
        try
        {
            string java = Path.Combine(home, "bin", "java.exe");
            if (!File.Exists(java) || !File.Exists(Path.Combine(home, "bin", "javaw.exe"))) return false;
            using var proc = Process.Start(new ProcessStartInfo(java, "-XshowSettings:properties -version") {
                UseShellExecute = false, CreateNoWindow = true, RedirectStandardError = true, RedirectStandardOutput = true
            });
            if (proc == null) return false;
            var stderr = proc.StandardError.ReadToEndAsync();
            var stdout = proc.StandardOutput.ReadToEndAsync();
            if (!proc.WaitForExit(8000)) { proc.Kill(); return false; }
            string info = stderr.GetAwaiter().GetResult() + stdout.GetAwaiter().GetResult();
            return proc.ExitCode == 0 &&
                Regex.IsMatch(info, @"(?m)^\s*java\.specification\.version\s*=\s*25\s*$") &&
                Regex.IsMatch(info, @"(?m)^\s*os\.arch\s*=\s*(amd64|x86_64)\s*$");
        } catch { return false; }
    }

    private static string? FindJava(string cache)
    {
        var homes = new List<string>();
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var env = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrWhiteSpace(env)) homes.Add(env.Trim('"'));
        if (Directory.Exists(cache)) homes.AddRange(Directory.GetDirectories(cache));
        foreach (var path in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(';'))
        {
            try { if (!string.IsNullOrWhiteSpace(path) && Path.IsPathRooted(path.Trim('"')) && File.Exists(Path.Combine(path.Trim('"'), "java.exe"))) homes.Add(Path.GetFullPath(Path.Combine(path.Trim('"'), ".."))); }
            catch { }
        }
        foreach (var root in new[] { Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData) })
            foreach (var vendor in new[] { "Java", "Eclipse Adoptium", "Microsoft", "Amazon Corretto", "BellSoft", "Azul", "Programs\\Eclipse Adoptium" })
            {
                try { var dir = Path.Combine(root, vendor); if (Directory.Exists(dir)) homes.AddRange(Directory.GetDirectories(dir)); } catch { }
            }
        foreach (var key in new[] { @"SOFTWARE\JavaSoft\JDK", @"SOFTWARE\JavaSoft\JRE", @"SOFTWARE\Eclipse Adoptium\JDK", @"SOFTWARE\Eclipse Adoptium\JRE" })
            foreach (var hive in new[] { Registry.LocalMachine, Registry.CurrentUser })
            {
                try {
                    using var reg = hive.OpenSubKey(key);
                    if (reg == null) continue;
                    foreach (var version in reg.GetSubKeyNames())
                    {
                        using var ver = reg.OpenSubKey(version);
                        using var hotspot = ver?.OpenSubKey("hotspot\\MSI");
                        var value = ver?.GetValue("JavaHome") as string ?? hotspot?.GetValue("Path") as string;
                        if (!string.IsNullOrWhiteSpace(value)) homes.Add(value);
                    }
                } catch { }
            }
        foreach (var home in homes)
            if (!string.IsNullOrWhiteSpace(home) && Path.IsPathRooted(home) && seen.Add(home) && IsJava25(home)) return home;
        return null;
    }

    private static string InstallJava(string zip, string cache)
    {
        Directory.CreateDirectory(cache);
        string temp = Path.Combine(cache, ".extract-" + Guid.NewGuid().ToString("N"));
        try {
            ExtractSafe(zip, temp);
            string home = Directory.GetDirectories(temp).Single(d => File.Exists(Path.Combine(d, "bin", "javaw.exe")));
            if (!IsJava25(home)) throw new IOException("Не удалось проверить Java 25 x64.");
            string destination = Path.Combine(cache, "temurin-25-" + Guid.NewGuid().ToString("N"));
            Directory.Move(home, destination);
            return destination;
        } finally { if (Directory.Exists(temp)) Directory.Delete(temp, true); }
    }

    private static async Task<string> GetMetadataAsync(string url, CancellationToken token)
    {
        using var response = await MetadataHttp.GetAsync(url, token);
        response.EnsureSuccessStatusCode();
        return await response.Content.ReadAsStringAsync();
    }

    private async Task DownloadAsync(string url, string file, string sha256, int start, int end, CancellationToken token)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != "https" ||
            sha256.Length != 64 || !sha256.All(Uri.IsHexDigit))
            throw new IOException("Некорректный адрес или контрольная сумма.");
        using var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, token);
        response.EnsureSuccessStatusCode();
        long? total = response.Content.Headers.ContentLength;
        using (var input = await response.Content.ReadAsStreamAsync())
        using (var output = File.Create(file))
        {
            var buffer = new byte[128 * 1024];
            long done = 0;
            int n;
            while ((n = await input.ReadAsync(buffer, 0, buffer.Length, token)) > 0)
            {
                await output.WriteAsync(buffer, 0, n, token);
                done += n;
                if (total is > 0) progress.Value = start + (int)Math.Max(0, Math.Min(end - start, (double)done / total.Value * (end - start)));
            }
        }
        string actual = await Task.Run(() => HashFile(file));
        if (!actual.Equals(sha256, StringComparison.OrdinalIgnoreCase)) throw new IOException("Контрольная сумма файла не совпала.");
        progress.Value = end;
    }

    private static void ExtractSafe(string archive, string destination)
    {
        Directory.CreateDirectory(destination);
        string prefix = Path.GetFullPath(destination) + Path.DirectorySeparatorChar;
        using var zip = ZipFile.OpenRead(archive);
        foreach (var entry in zip.Entries)
        {
            string target = Path.GetFullPath(Path.Combine(destination, entry.FullName));
            if (!target.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
                throw new IOException("Недопустимый путь в архиве.");
            if (string.IsNullOrEmpty(entry.Name)) Directory.CreateDirectory(target);
            else { Directory.CreateDirectory(Path.GetDirectoryName(target)!); entry.ExtractToFile(target, false); }
        }
    }

    private static void CreateShortcut(string target, string bootstrap)
    {
        var type = Type.GetTypeFromProgID("WScript.Shell") ?? throw new InvalidOperationException("WScript.Shell недоступен.");
        dynamic shell = Activator.CreateInstance(type)!;
        dynamic link = shell.CreateShortcut(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "AVRORA.lnk"));
        try {
            link.TargetPath = bootstrap; link.Arguments = ""; link.WorkingDirectory = target;
            string icon = Path.Combine(target, "runtime", "favicon.ico");
            if (File.Exists(icon)) link.IconLocation = icon + ",0";
            link.Save();
        } finally { Marshal.FinalReleaseComObject(link); Marshal.FinalReleaseComObject(shell); }
    }
}
