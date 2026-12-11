package pro.gravit.launcher.gui.core.update

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

internal fun ClientManifestFile.matchesContent(path: Path): Boolean {
    if (Files.size(path) != size) return false
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(Files.newInputStream(path, NOFOLLOW_LINKS), digest).use { stream ->
        stream.transferTo(java.io.OutputStream.nullOutputStream())
    }
    return MessageDigest.isEqual(digest.digest(), HexFormat.of().parseHex(sha256))
}
