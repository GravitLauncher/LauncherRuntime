package pro.gravit.launcher.gui.core.update

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class LauncherUpdateInstaller(private val verifier: LauncherUpdateVerifier) {
    fun install(
        release: LauncherRelease,
        downloaded: Path,
        target: Path,
        platform: String,
        architecture: String,
    ) {
        verifier.verifyManifest(release, platform, architecture)
        val destination = target.toAbsolutePath().normalize()
        require(Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)) { "Launcher target must be an existing file" }
        require(Files.isRegularFile(downloaded, LinkOption.NOFOLLOW_LINKS) && !Files.isSameFile(downloaded, destination)) {
            "Update must be a separate regular file"
        }

        val staged = Files.createTempFile(destination.parent, ".avrora-update-", ".tmp")
        try {
            Files.newInputStream(downloaded, LinkOption.NOFOLLOW_LINKS).use { input ->
                Files.newOutputStream(staged).use { output -> input.transferTo(output) }
            }
            verifier.verifyArtifact(release, staged, platform, architecture)
            Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staged)
        }
    }
}
