package pro.gravit.launcher.gui.core.update

import java.util.Locale

internal data class LauncherTarget(val platform: String, val architecture: String) {
    companion object {
        fun current(): LauncherTarget {
            val os = System.getProperty("os.name")
            val platform = when {
                os.startsWith("Windows", ignoreCase = true) -> "windows"
                os.startsWith("Mac", ignoreCase = true) -> "macos"
                os.equals("Linux", ignoreCase = true) -> "linux"
                else -> error("Unsupported launcher platform")
            }
            val architecture = when (System.getProperty("os.arch").lowercase(Locale.ROOT)) {
                "amd64", "x86_64" -> "x86_64"
                "aarch64", "arm64" -> "aarch64"
                else -> error("Unsupported launcher architecture")
            }
            return LauncherTarget(platform, architecture)
        }
    }
}