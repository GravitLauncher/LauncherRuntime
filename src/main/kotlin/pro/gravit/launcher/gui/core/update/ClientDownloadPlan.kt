package pro.gravit.launcher.gui.core.update

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

class ClientDownloadPlan(private val verifier: ClientManifestVerifier) {
    fun requiredFiles(root: Path, manifest: ClientManifest, channel: String): List<ClientManifestFile> {
        val verified = verifier.verify(manifest, channel)
        require(Files.isDirectory(root, NOFOLLOW_LINKS)) { "Game directory must exist and must not be a symbolic link" }
        val realRoot = root.toRealPath()
        return verified.files.filterNot { file -> matches(realRoot, file) }
    }

    private fun matches(root: Path, file: ClientManifestFile): Boolean {
        var path = root
        val segments = file.path.split('/')
        for ((index, segment) in segments.withIndex()) {
            path = path.resolve(segment)
            val attributes = try {
                Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            } catch (_: NoSuchFileException) {
                return false
            }
            require(!attributes.isSymbolicLink && path.toRealPath() == path) {
                "Client path traverses a filesystem link"
            }
            if (index == segments.lastIndex) {
                require(attributes.isRegularFile) { "A client file path is not a regular file" }
                if (attributes.size() != file.size) return false
            } else {
                require(attributes.isDirectory) { "A client path parent is not a directory" }
            }
        }

        return file.matchesContent(path)
    }
}
