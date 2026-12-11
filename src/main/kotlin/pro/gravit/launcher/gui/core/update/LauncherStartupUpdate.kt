package pro.gravit.launcher.gui.core.update

import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.TimeUnit

object LauncherStartupUpdate {
    @JvmStatic
    fun scheduleIfConfigured(target: Path): Boolean {
        val configured = System.getenv("AVRORA_LAUNCHER_UPDATER_JAR") ?: return false
        val updater = Path.of(configured)
        require(updater.isAbsolute && Files.isRegularFile(updater, NOFOLLOW_LINKS)) { "Invalid standalone Avrora updater" }
        require(Files.isRegularFile(target, NOFOLLOW_LINKS) && target.fileName.toString().endsWith(".jar")) {
            "Avrora updates require an installed launcher JAR"
        }
        require(!Files.isSameFile(updater, target)) { "The updater must be a separate JAR" }

        val origin = requireNotNull(System.getenv("AVRORA_BACKEND_URL")) { "Missing Avrora backend URL" }
        val publicKey = requireNotNull(System.getenv("AVRORA_LAUNCHER_PUBLIC_KEY")) { "Missing launcher verification key" }
        val verifier = LauncherUpdateVerifier(publicKey)
        val platform = LauncherTarget.current()
        val release = LauncherReleaseCatalog(origin, verifier)
            .latest(platform.platform, platform.architecture).get(8, TimeUnit.SECONDS).orElse(null) ?: return false
        if (verifier.matchesArtifact(release, target)) return false

        val parent = ProcessHandle.current()
        val start = parent.info().startInstant().orElseThrow()
        val javaBin = Path.of(System.getProperty("java.home"), "bin", if (platform.platform == "windows") "java.exe" else "java")
        val manifest = Gson().toJson(release).toByteArray(Charsets.UTF_8)
        require(manifest.size <= LauncherUpdater.MAX_MANIFEST_BYTES) { "Launcher manifest too large" }
        val child = ProcessBuilder(
            javaBin.toString(), "-jar", updater.toString(),
            parent.pid().toString(), start.toString(), "-", "--download", target.toString(),
        ).redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            child.outputStream.use { it.write(manifest) }
        } catch (failure: Exception) {
            child.destroy()
            throw failure
        }
        return true
    }
}