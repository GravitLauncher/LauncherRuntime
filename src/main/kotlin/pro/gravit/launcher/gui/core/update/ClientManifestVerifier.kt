package pro.gravit.launcher.gui.core.update

import java.net.URI
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale

class ClientManifestVerifier(publicKey: String) {
    private val key = KeyFactory.getInstance("Ed25519").generatePublic(
        X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)),
    )

    fun verify(manifest: ClientManifest, expectedChannel: String): ClientManifest {
        require(manifest.formatVersion == 1 && manifest.channel == expectedChannel && expectedChannel in channels)
        require(manifest.protocolVersion > 0 && version.matches(manifest.version) && version.matches(manifest.minLauncherVersion))
        require(manifest.files.size in 1..10_000)

        val files = java.util.List.copyOf(manifest.files)
        files.forEach(::validateFile)
        val paths = files.map { it.path.lowercase(Locale.ROOT) }
        val unique = paths.toHashSet()
        require(unique.size == paths.size && paths.none { path ->
            path.indices.any { path[it] == '/' && path.substring(0, it) in unique }
        }) { "Conflicting client file paths" }

        val snapshot = manifest.copy(files = files)
        require(snapshot.signature.length == 88) { "Invalid client manifest signature" }
        val bytes = Base64.getDecoder().decode(snapshot.signature)
        require(bytes.size == 64 && Signature.getInstance("Ed25519").run {
            initVerify(key)
            update(snapshot.signingPayload())
            verify(bytes)
        }) { "Invalid client manifest signature" }
        return snapshot
    }

    private fun validateFile(file: ClientManifestFile) {
        require(file.path.length in 1..240 && file.path.split('/').all {
            segment.matches(it) && !it.endsWith('.') && it.substringBefore('.').uppercase(Locale.ROOT) !in deviceNames
        }) { "Unsafe client file path" }
        require(file.size >= 0 && sha256.matches(file.sha256) && file.url.length <= 2048)
        val uri = URI.create(file.url)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null)
    }

    companion object {
        internal val channels = setOf("development", "testing", "production")
        private val version = Regex("[A-Za-z0-9][A-Za-z0-9.+_-]{0,63}")
        private val segment = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,127}")
        private val sha256 = Regex("[0-9a-f]{64}")
        private val deviceNames = setOf("CON", "PRN", "AUX", "NUL") +
            (1..9).flatMap { listOf("COM$it", "LPT$it") }
    }
}
