$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
if (-not [Environment]::Is64BitOperatingSystem) { throw 'Windows x64 required' }
# Windows supports PNG-compressed ICO entries. Preserve the 96x96 AVRORA artwork.
$png = [IO.File]::ReadAllBytes((Join-Path $PWD 'runtime/favicon.png'))
$ico = [IO.MemoryStream]::new()
$writer = [IO.BinaryWriter]::new($ico)
$writer.Write([uint16]0); $writer.Write([uint16]1); $writer.Write([uint16]1)
$writer.Write([byte]96); $writer.Write([byte]96); $writer.Write([byte]0); $writer.Write([byte]0)
$writer.Write([uint16]1); $writer.Write([uint16]32)
$writer.Write([uint32]$png.Length); $writer.Write([uint32]22); $writer.Write($png)
$writer.Flush()
[IO.File]::WriteAllBytes((Join-Path $PWD 'runtime/favicon.ico'), $ico.ToArray())
[IO.File]::WriteAllBytes((Join-Path $PWD 'installer/avrora.ico'), $ico.ToArray())
$writer.Dispose()
.\gradlew.bat packagePreview
if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed' }
$zip = Join-Path $PWD 'build\distribution\AVRORA-launcher-win-x64.zip'
(Get-FileHash $zip -Algorithm SHA256).Hash.ToLowerInvariant() | Set-Content -Encoding ascii "$zip.sha256"
dotnet publish installer/AVRORA.Setup.csproj -c Release -r win-x64 --self-contained true -o build/distribution/setup
if ($LASTEXITCODE -ne 0) { throw 'Installer build failed' }
Write-Host 'Publish ZIP, ZIP.sha256 and setup/AVRORA-Setup.exe in GitHub release preview-installer-v1.'
