package pro.gravit.launcher.gui.core.update

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.HexFormat

class LauncherUpdateVerifier(publicKey: String) {
    private val key = KeyFactory.getInstance("Ed25519").generatePublic(
        X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)),
    )

    fun verifyManifest(release: LauncherRelease, platform: String, architecture: String): URI {
        require(release.platform == platform && release.architecture == architecture) { "Update target does not match" }
        require(release.sha256.matches(Regex("[0-9a-f]{64}"))) { "Invalid update digest" }
        require(release.signature.length == 88) { "Invalid update signature" }
        val bytes = Base64.getDecoder().decode(release.signature)
        require(bytes.size == 64 && Signature.getInstance("Ed25519").run {
            initVerify(key)
            update(payload(release))
            verify(bytes)
        }) { "Invalid update signature" }

        return URI.create(release.downloadUrl).also {
            require(it.scheme == "https" && it.host != null && it.userInfo == null && it.fragment == null) {
                "Invalid update URL"
            }
        }
    }

    fun verifyArtifact(release: LauncherRelease, file: Path, platform: String, architecture: String) {
        verifyManifest(release, platform, architecture)
        require(matchesArtifact(release, file)) { "Update file does not match the signed digest" }
    }

    internal fun matchesArtifact(release: LauncherRelease, file: Path): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(file), digest).use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (stream.read(buffer) != -1) {
                // DigestInputStream hashes bytes as they are read.
            }
        }
        return MessageDigest.isEqual(digest.digest(), HexFormat.of().parseHex(release.sha256))
    }

    private fun payload(release: LauncherRelease): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.write("avrora-launcher-release-v1\u0000".toByteArray(Charsets.UTF_8))
            for (field in listOf(
                release.version, release.minimumVersion, release.platform, release.architecture,
                release.downloadUrl, release.sha256, release.changelog,
            )) {
                val encoded = field.toByteArray(Charsets.UTF_8)
                output.writeInt(encoded.size)
                output.write(encoded)
            }
            output.writeBoolean(release.mandatory)
        }
        return bytes.toByteArray()
    }
}
