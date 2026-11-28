using System.Diagnostics;
using System.IO.Compression;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text.Json;
using System.Runtime.InteropServices;

namespace AvroraSetup;

internal static class Program
{
    [STAThread]
    static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new SetupForm());
    }
}

internal sealed class SetupForm : Form
{
    private const string Release = "https://github.com/MoiseiSCX/AVRORA-Launcher/releases/download/preview-installer-v1/";
    private const string BundleName = "AVRORA-launcher-win-x64.zip";
    private const string JavaApi = "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse";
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
        layout.Controls.Add(new Label { Text = "Папка установки лаунчера и Java 25", AutoSize = true }, 0, 1);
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
            if (RuntimeInformation.OSArchitecture != Architecture.X64) throw new InvalidOperationException("Поддерживается Windows x64.");
            if (!Path.IsPathFullyQualified(folder.Text.Trim())) throw new IOException("Укажите полный путь.");
            string target = Path.TrimEndingDirectorySeparator(Path.GetFullPath(folder.Text.Trim()));
            string parent = Path.GetDirectoryName(target) ?? throw new IOException("Выберите отдельную папку, а не корень диска.");
            if (Directory.Exists(target) && Directory.EnumerateFileSystemEntries(target).Any())
                throw new IOException("Выберите новую или пустую папку. Существующие файлы не будут перезаписаны.");
            Directory.CreateDirectory(parent);
            work = Path.Combine(parent, ".avrora-setup-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(work);
            string staging = Path.Combine(work, "app");
            Directory.CreateDirectory(staging);
            status.Text = "Проверка доступности сборки AVRORA…";
            string bundleHash = (await Http.GetStringAsync(Release + BundleName + ".sha256")).Trim().Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries)[0];
            status.Text = "Получение Java 25 (Eclipse Temurin)…";
            using var json = JsonDocument.Parse(await Http.GetStringAsync(JavaApi));
            var pkg = json.RootElement[0].GetProperty("binary").GetProperty("package");
            string javaUrl = pkg.GetProperty("link").GetString()!;
            string javaHash = pkg.GetProperty("checksum").GetString()!;
            string javaZip = Path.Combine(work, "java.zip"), bundleZip = Path.Combine(work, "launcher.zip");
            await DownloadAsync(javaUrl, javaZip, javaHash, "Загрузка Java 25", 0, 60);
            await DownloadAsync(Release + BundleName, bundleZip, bundleHash, "Загрузка AVRORA", 60, 90);
            status.Text = "Распаковка и проверка файлов…";
            await Task.Run(() => {
                string javaExtract = Path.Combine(work, "java");
                ExtractSafe(javaZip, javaExtract);
                var javaHome = Directory.GetDirectories(javaExtract).Single(d => File.Exists(Path.Combine(d, "bin", "javaw.exe")));
                ExtractSafe(bundleZip, staging);
                Directory.Move(javaHome, Path.Combine(staging, "java"));
                if (!File.Exists(Path.Combine(staging, "runtime", "scenes", "login", "login.fxml")) ||
                    !File.Exists(Path.Combine(staging, "java", "bin", "javaw.exe")) ||
                    !Directory.Exists(Path.Combine(staging, "lib")) ||
                    !Directory.EnumerateFiles(Path.Combine(staging, "lib"), "*.jar").Any())
                    throw new IOException("Неполная сборка лаунчера.");
                if (Directory.Exists(target)) Directory.Delete(target, false);
                Directory.Move(staging, target);
            });
            installed = true; progress.Value = 100;
            string javaw = Path.Combine(target, "java", "bin", "javaw.exe");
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
            while ((n = await input.ReadAsync(buffer)) > 0)
            {
                await output.WriteAsync(buffer.AsMemory(0, n));
                done += n;
                status.Text = $"{label}: {done / 1048576.0:F1} МБ";
                if (total is > 0) progress.Value = start + (int)Math.Clamp((double)done / total.Value * (end - start), 0, end - start);
            }
        }
        using var stream = File.OpenRead(file);
        string actual = Convert.ToHexString(await SHA256.HashDataAsync(stream));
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
