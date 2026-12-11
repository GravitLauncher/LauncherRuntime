package pro.gravit.launcher.gui.core.update

import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit

object LauncherUpdater {
    internal const val MAX_MANIFEST_BYTES = 256 * 1024
    @JvmStatic
    fun main(args: Array<String>) {
        val key = requireNotNull(System.getenv("AVRORA_LAUNCHER_PUBLIC_KEY")) { "Missing launcher verification key" }
        run(args, key)
    }

    internal fun run(args: Array<String>, publicKey: String) {
        require(args.size == 5) { "Expected launcher PID, launcher start time, manifest, artifact and target" }
        val parentId = args[0].toLong()
        require(parentId > 0 && parentId != ProcessHandle.current().pid()) { "Invalid launcher PID" }
        val start = Instant.parse(args[1])
        val manifest = (if (args[2] == "-") System.`in` else Files.newInputStream(Path.of(args[2]))).use { input ->
            val bytes = input.readNBytes(MAX_MANIFEST_BYTES + 1)
            require(bytes.size <= MAX_MANIFEST_BYTES) { "Launcher manifest too large" }
            requireNotNull(Gson().fromJson(bytes.toString(Charsets.UTF_8), LauncherRelease::class.java))
        }
        val (platform, architecture) = LauncherTarget.current()

        val verifier = LauncherUpdateVerifier(publicKey)
        verifier.verifyManifest(manifest, platform, architecture)
        ProcessHandle.of(parentId).ifPresent { parent ->
            if (parent.info().startInstant().orElseThrow() == start) {
                parent.onExit().get(60, TimeUnit.SECONDS)
            }
        }
        val installer = LauncherUpdateInstaller(verifier)
        val target = Path.of(args[4])
        if (args[3] == "--download") {
            val artifact = LauncherUpdateDownload(verifier).download(manifest, platform, architecture)
            try {
                installer.install(manifest, artifact, target, platform, architecture)
            } finally {
                Files.deleteIfExists(artifact)
            }
        } else {
            installer.install(manifest, Path.of(args[3]), target, platform, architecture)
        }
    }
}
