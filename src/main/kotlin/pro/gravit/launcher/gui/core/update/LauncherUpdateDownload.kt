package pro.gravit.launcher.gui.core.update

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration

class LauncherUpdateDownload internal constructor(
    private val verifier: LauncherUpdateVerifier,
    private val transfer: (URI, Path) -> Unit,
) {
    constructor(verifier: LauncherUpdateVerifier) : this(verifier, http)

    internal constructor(verifier: LauncherUpdateVerifier, client: HttpClient) :
        this(verifier, { url, target -> downloadHttps(client, url, target) })

    fun download(release: LauncherRelease, platform: String, architecture: String): Path {
        val url = verifier.verifyManifest(release, platform, architecture)
        val file = Files.createTempFile("avrora-download-", ".tmp")
        var verified = false
        try {
            transfer(url, file)
            verifier.verifyArtifact(release, file, platform, architecture)
            verified = true
            return file
        } finally {
            if (!verified) Files.deleteIfExists(file)
        }
    }

    private companion object {
        const val MAX_BYTES = 512 * 1024 * 1024L
        val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()

        fun downloadHttps(client: HttpClient, url: URI, target: Path) {
            val request = HttpRequest.newBuilder(url).timeout(Duration.ofMinutes(3)).GET().build()
            val sink = BodyHandlers.ofFile(target, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
            val response = client.send(request, BodyHandlers.limiting(sink, MAX_BYTES))
            check(response.statusCode() == 200) { "Launcher download returned HTTP ${response.statusCode()}" }
        }
    }
}
