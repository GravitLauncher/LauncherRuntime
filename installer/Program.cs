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
        Application.Run(new SetupForm());
    }
}

internal sealed class SetupForm : Form
{
    private const string Release = "https://github.com/MoiseiSCX/AVRORA-Launcher/releases/download/preview-installer-v2/";
    private const string BundleName = "AVRORA-launcher-win-x64.zip";
    private const string JavaApi = "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=x64&image_type=jre&os=windows&vendor=eclipse";
    private const string MainClass = "pro.gravit.launcher.gui.preview.PreviewLauncher";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(30) };
    private readonly TextBox folder = new() { Text = @"C:\AVRORA\Launcher", Dock = DockStyle.Fill };
    private readonly Button browse = new() { Text = "Обзор", AutoSize = true };
    private readonly Button install = new() { Text = "УСТАНОВИТЬ", Height = 44, Dock = DockStyle.Fill };
    private readonly CheckBox desktop = new() { Text = "Создать ярлык на рабочем столе", Checked = true, AutoSize = true };
    private readonly CheckBox launch = new() { Text = "Запустить AVRORA после установки", Checked = true, AutoSize = true };
    private readonly ProgressBar progress = new() { Height = 18, Dock = DockStyle.Fill };
    private readonly Label status = new() { Text = "Готово к установке", AutoSize = true, MaximumSize = new Size(480, 0) };
    private bool busy;

    public SetupForm()
    {
        Text = "AVRORA — установка";
        Icon = System.Drawing.Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        ClientSize = new Size(540, 350);
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        Font = new Font("Segoe UI", 10);
        BackColor = Color.FromArgb(16, 16, 16);
        ForeColor = Color.FromArgb(216, 209, 194);
        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(24), ColumnCount = 1, RowCount = 8 };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        foreach (int h in new[] { 56, 27, 39, 32, 32, 42, 24 }) layout.RowStyles.Add(new RowStyle(SizeType.Absolute, h));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.Controls.Add(new Label { Text = "AVRORA", Font = new Font("Segoe UI", 28, FontStyle.Bold), AutoSize = true }, 0, 0);
        layout.Controls.Add(new Label { Text = "Папка установки лаунчера", AutoSize = true }, 0, 1);
        var row = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2 };
        row.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        row.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        folder.BackColor = Color.FromArgb(28, 27, 26);
        folder.ForeColor = ForeColor;
        row.Controls.Add(folder, 0, 0); row.Controls.Add(browse, 1, 0);
        layout.Controls.Add(row, 0, 2);
        layout.Controls.Add(desktop, 0, 3); layout.Controls.Add(launch, 0, 4);
        layout.Controls.Add(status, 0, 5); layout.Controls.Add(progress, 0, 6);
        layout.Controls.Add(install, 0, 7);
        foreach (var button in new[] { browse, install }) {
            button.FlatStyle = FlatStyle.Flat;
            button.BackColor = Color.FromArgb(201, 106, 27);
            button.ForeColor = Color.FromArgb(25, 21, 18);
        }
        Controls.Add(layout);
        browse.Click += (_, _) => { using var dialog = new FolderBrowserDialog(); if (Directory.Exists(folder.Text)) dialog.SelectedPath = folder.Text; if (dialog.ShowDialog(this) == DialogResult.OK) folder.Text = dialog.SelectedPath; };
        install.Click += async (_, _) => await InstallAsync();
        FormClosing += (_, e) => { if (busy) e.Cancel = true; };
    }

    private async Task InstallAsync()
    {
        if (busy) return;
        busy = true; install.Enabled = browse.Enabled = folder.Enabled = desktop.Enabled = launch.Enabled = false;
        string? work = null;
        bool installed = false;
        try
        {
            if (!Environment.Is64BitOperatingSystem || !Environment.Is64BitProcess) throw new InvalidOperationException("Поддерживается Windows x64.");
            if (!Regex.IsMatch(folder.Text.Trim(), @"^[A-Za-z]:[\\/]")) throw new IOException("Укажите полный локальный путь.");
            string target = Path.GetFullPath(folder.Text.Trim());
            if (target.Length > 3) target = target.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            string parent = Path.GetDirectoryName(target) ?? throw new IOException("Выберите отдельную папку, а не корень диска.");
            string cache = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AVRORA", "runtimes");
            if (Overlaps(target, cache)) throw new IOException("Папка лаунчера должна быть отдельно от Java.");
            string manifest = Path.Combine(target, ".avrora-files");
            if (Directory.Exists(target) && Directory.EnumerateFileSystemEntries(target).Any() && !File.Exists(manifest))
                throw new IOException("Выберите новую папку. Старая установка и её файлы будут сохранены.");
            Directory.CreateDirectory(parent);
            work = Path.Combine(parent, ".avrora-setup-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(work);
            string staging = Path.Combine(work, "app");
            Directory.CreateDirectory(staging);
            status.Text = "Проверка Java 25…";
            string? javaHome = await Task.Run(() => FindJava(cache));
            if (javaHome == null)
            {
                status.Text = "Получение Java 25 (Eclipse Temurin JRE)…";
                var json = new JavaScriptSerializer { MaxJsonLength = 4000000 };
                var assets = json.DeserializeObject(await Http.GetStringAsync(JavaApi)) as object[];
                if (assets == null || assets.Length == 0) throw new IOException("Java 25 недоступна.");
                var asset = (Dictionary<string, object>)assets[0];
                var binary = (Dictionary<string, object>)asset["binary"];
                var pkg = (Dictionary<string, object>)binary["package"];
                string javaZip = Path.Combine(work, "java.zip");
                await DownloadAsync((string)pkg["link"], javaZip, (string)pkg["checksum"], "Загрузка Java 25", 0, 60);
                status.Text = "Установка Java 25…";
                javaHome = await Task.Run(() => InstallJava(javaZip, cache));
            }
            progress.Value = 60;
            status.Text = "Проверка файлов лаунчера…";
            string bundleHash = (await Http.GetStringAsync(Release + BundleName + ".sha256")).Trim().Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries)[0];
            bool current = await Task.Run(() => IsCurrent(target, bundleHash));
            if (!current)
            {
                string bundleZip = Path.Combine(work, "launcher.zip");
                await DownloadAsync(Release + BundleName, bundleZip, bundleHash, "Загрузка AVRORA", 60, 90);
                status.Text = "Установка и проверка файлов AVRORA…";
                await Task.Run(() => {
                    ExtractSafe(bundleZip, staging);
                    if (!File.Exists(Path.Combine(staging, "runtime", "scenes", "login", "login.fxml")) ||
                        !File.Exists(Path.Combine(staging, "lib", "AVRORA-preview.jar")))
                        throw new IOException("Неполная сборка лаунчера.");
                    var entries = Directory.EnumerateFiles(staging, "*", SearchOption.AllDirectories)
                        .Select(file => HashFile(file) + " " + file.Substring(staging.Length + 1)).ToArray();
                    File.WriteAllLines(Path.Combine(staging, ".avrora-files"), new[] { bundleHash }.Concat(entries));
                    Directory.CreateDirectory(target);
                    // Only replace files belonging to this distribution. Other data is untouched.
                    foreach (string file in Directory.EnumerateFiles(staging, "*", SearchOption.AllDirectories))
                    {
                        if (Path.GetFileName(file) == ".avrora-files") continue;
                        string dest = Path.Combine(target, file.Substring(staging.Length + 1));
                        Directory.CreateDirectory(Path.GetDirectoryName(dest)!);
                        if (!File.Exists(dest) || !HashFile(dest).Equals(HashFile(file), StringComparison.OrdinalIgnoreCase))
                            File.Copy(file, dest, true);
                    }
                    File.Copy(Path.Combine(staging, ".avrora-files"), manifest, true);
                });
            }
            installed = true; progress.Value = 100;
            string javaw = Path.Combine(javaHome!, "bin", "javaw.exe");
            string arguments = "-cp \"lib\\*\" " + MainClass;
            if (desktop.Checked)
            {
                try { CreateShortcut(target, javaw, arguments); }
                catch (Exception ex) { MessageBox.Show(this, "Лаунчер установлен, но ярлык не создан: " + ex.Message, "AVRORA"); }
            }
            status.Text = "AVRORA установлен";
            if (launch.Checked) Process.Start(new ProcessStartInfo(javaw, arguments) { WorkingDirectory = target, UseShellExecute = false });
            MessageBox.Show(this, "Установка завершена.", "AVRORA");
        }
        catch (Exception ex)
        {
            status.Text = installed ? "Установка завершена; ошибка запуска." : "Установка не завершена.";
            MessageBox.Show(this, ex.Message, "AVRORA", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally
        {
            if (work != null) { try { Directory.Delete(work, true); } catch { } }
            busy = false; install.Enabled = browse.Enabled = folder.Enabled = desktop.Enabled = launch.Enabled = true;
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
            try { if (File.Exists(Path.Combine(path.Trim('"'), "java.exe"))) homes.Add(Path.GetFullPath(Path.Combine(path.Trim('"'), ".."))); }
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
            if (seen.Add(home) && IsJava25(home)) return home;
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

    private async Task DownloadAsync(string url, string file, string sha256, string label, int start, int end)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != "https" ||
            sha256.Length != 64 || !sha256.All(Uri.IsHexDigit))
            throw new IOException("Некорректный адрес или контрольная сумма.");
        using var response = await Http.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead);
        response.EnsureSuccessStatusCode();
        long? total = response.Content.Headers.ContentLength;
        using (var input = await response.Content.ReadAsStreamAsync())
        using (var output = File.Create(file))
        {
            var buffer = new byte[128 * 1024];
            long done = 0;
            int n;
            while ((n = await input.ReadAsync(buffer, 0, buffer.Length)) > 0)
            {
                await output.WriteAsync(buffer, 0, n);
                done += n;
                status.Text = $"{label}: {done / 1048576.0:F1} МБ";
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

    private static void CreateShortcut(string target, string javaw, string arguments)
    {
        var type = Type.GetTypeFromProgID("WScript.Shell") ?? throw new InvalidOperationException("WScript.Shell недоступен.");
        dynamic shell = Activator.CreateInstance(type)!;
        dynamic link = shell.CreateShortcut(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "AVRORA.lnk"));
        try {
            link.TargetPath = javaw; link.Arguments = arguments; link.WorkingDirectory = target;
            string icon = Path.Combine(target, "runtime", "favicon.ico");
            if (File.Exists(icon)) link.IconLocation = icon + ",0";
            link.Save();
        } finally { Marshal.FinalReleaseComObject(link); Marshal.FinalReleaseComObject(shell); }
    }
}
