package pro.gravit.launcher.gui.core.update

data class LauncherRelease(
    val version: String,
    val minimumVersion: String,
    val platform: String,
    val architecture: String,
    val downloadUrl: String,
    val sha256: String,
    val changelog: String,
    val mandatory: Boolean,
    val signature: String,
)
