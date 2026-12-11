package pro.gravit.launcher.gui.core.update

import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

internal class ClientDownloadCache(private val root: Path) {
    fun download(file: ClientManifestFile, destination: Path, transfer: (Path) -> Unit) {
        Files.createDirectories(root)
        require(Files.isDirectory(root, NOFOLLOW_LINKS)) { "Invalid client download cache directory" }
        val directory = root.toRealPath()
        val key = "${file.sha256}-${file.size}"
        val lockPath = directory.resolve("${file.sha256.take(2)}.lock")
        FileChannel.open(lockPath, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            }
            if (lock == null) {
                transfer(destination)
                return
            }
            lock.use {
                val partial = directory.resolve("$key.part")
                if (Files.notExists(partial, NOFOLLOW_LINKS)) Files.createFile(partial)
                require(Files.isRegularFile(partial, NOFOLLOW_LINKS)) { "Invalid partial client download" }

                if (!file.matchesContent(partial)) {
                    if (Files.size(partial) >= file.size) {
                        Files.newOutputStream(partial, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS).close()
                    }
                    transfer(partial)
                    if (!file.matchesContent(partial)) {
                        Files.deleteIfExists(partial)
                        error("Downloaded file does not match the client manifest")
                    }
                }
                Files.copy(partial, destination, REPLACE_EXISTING, NOFOLLOW_LINKS)
                Files.deleteIfExists(partial)
            }
        }
    }
}