# AVRORA Setup (Windows x64)
This is a C# WinForms web installer for the current offline UI preview. It is not a production Gravit launcher distribution. No server login or game download has been connected yet.

Build on Windows with Java 25 and .NET 8 SDK:
```powershell
powershell -ExecutionPolicy Bypass -File installer/Build-Release.ps1
```

Upload the three output files to a public GitHub Release tagged `preview-installer-v1`:
- `build/distribution/AVRORA-launcher-win-x64.zip`
- `build/distribution/AVRORA-launcher-win-x64.zip.sha256`
- `build/distribution/setup/AVRORA-Setup.exe`

The installer downloads the current Temurin 25 JDK ZIP (official Adoptium API), verifies SHA-256 for both downloads, unpacks locally under C:\AVRORA\Launcher (or chosen empty folder), optionally creates a desktop shortcut, and launches using its bundled Java. It does not modify global JAVA_HOME or PATH, overwrite existing game files, or require .NET on the player's PC. If C: access is denied choose a writable directory. No elevation is requested. The game directory remains independently configurable. SHA-256 files protect against accidental corruption; a production release should also use code signing and a signed manifest. The STALWAR background must be present in runtime/images/avrora/background.jpg at build time if desired (not currently in Git). This setup is unsigned and has not been tested on Windows.
