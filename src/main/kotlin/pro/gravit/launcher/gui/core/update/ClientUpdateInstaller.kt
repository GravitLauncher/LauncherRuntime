package pro.gravit.launcher.gui.core.update

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardCopyOption.COPY_ATTRIBUTES

class ClientUpdateInstaller internal constructor(
    private val plan: ClientDownloadPlan,
    private val replace: (Path, Path) -> Unit,
) {
    constructor(verifier: ClientManifestVerifier) : this(ClientDownloadPlan(verifier), ::atomicReplace)

    fun install(root: Path, manifest: ClientManifest, channel: String, staged: StagedClientFiles) {
        val missing = plan.requiredFiles(root, manifest, channel)
        require(staged.files.keys == missing.toSet()) { "Prepared files no longer match the game directory" }
        val realRoot = root.toRealPath()
        val completed = mutableListOf<Pair<Path, Path?>>()
        try {
            for (file in missing) {
                val destination = destination(realRoot, file.path)
                val source = staged.files.getValue(file)
                val next = Files.createTempFile(destination.parent, ".avrora-next-", ".tmp")
                var backup: Path? = null
                try {
                    Files.copy(source, next, REPLACE_EXISTING, NOFOLLOW_LINKS)
                    check(Files.isRegularFile(next, NOFOLLOW_LINKS) && file.matchesContent(next)) {
                        "Prepared file does not match the client manifest"
                    }
                    if (Files.exists(destination, NOFOLLOW_LINKS)) {
                        backup = Files.createTempFile(destination.parent, ".avrora-backup-", ".tmp")
                        Files.copy(destination, backup, REPLACE_EXISTING, NOFOLLOW_LINKS, COPY_ATTRIBUTES)
                    }
                    replace(next, destination)
                    completed += destination to backup
                    backup = null
                } finally {
                    Files.deleteIfExists(next)
                    backup?.let(Files::deleteIfExists)
                }
            }
        } catch (failure: Exception) {
            for ((target, backup) in completed.asReversed()) {
                try {
                    if (backup == null) Files.deleteIfExists(target) else atomicReplace(backup, target)
                } catch (restore: IOException) {
                    failure.addSuppressed(restore)
                }
            }
            throw failure
        }
        for ((_, backup) in completed) backup?.let(Files::deleteIfExists)
    }

    private fun destination(root: Path, relative: String): Path {
        val parts = relative.split('/')
        var directory = root
        for (part in parts.dropLast(1)) {
            directory = directory.resolve(part)
            if (Files.notExists(directory, NOFOLLOW_LINKS)) Files.createDirectory(directory)
            require(Files.isDirectory(directory, NOFOLLOW_LINKS) && directory.toRealPath() == directory) {
                "Client directory traverses a filesystem link"
            }
        }
        return directory.resolve(parts.last()).also { path ->
            require(Files.notExists(path, NOFOLLOW_LINKS) ||
                Files.isRegularFile(path, NOFOLLOW_LINKS) && path.toRealPath() == path) {
                "Client file is not a regular file"
            }
        }
    }

    private companion object {
        fun atomicReplace(source: Path, target: Path) {
            Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
        }
    }
}
