package pro.gravit.launcher.gui.core.update

import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import java.util.Optional
import java.util.concurrent.CompletableFuture

class LauncherReleaseCatalog(origin: String, private val verifier: LauncherUpdateVerifier) {
    private val backend = URI.create(origin).also {
        require(it.host != null && it.userInfo == null && it.query == null && it.fragment == null)
        require(it.path.isEmpty() || it.path == "/")
        require(it.scheme == "https" || it.scheme == "http" && it.host in setOf("localhost", "127.0.0.1", "[::1]"))
    }

    fun latest(platform: String, architecture: String): CompletableFuture<Optional<LauncherRelease>> {
        require(target.matches(platform) && target.matches(architecture))
        val endpoint = backend.resolve("/api/v1/launcher/releases/latest?platform=$platform&architecture=$architecture")
        val request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5)).GET().build()

        return http.sendAsync(request, BodyHandlers.limiting(BodyHandlers.ofByteArray(), 256 * 1024L))
            .thenApply { response ->
                when (response.statusCode()) {
                    404 -> Optional.empty()
                    200 -> {
                        val release = requireNotNull(gson.fromJson(
                            response.body().toString(Charsets.UTF_8), LauncherRelease::class.java,
                        )) { "Missing launcher release" }
                        verifier.verifyManifest(release, platform, architecture)
                        Optional.of(release)
                    }
                    else -> error("Launcher release catalog returned HTTP ${response.statusCode()}")
                }
            }
    }

    private companion object {
        val target = Regex("[a-z0-9_-]{1,32}")
        val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
        val gson = Gson()
    }
}
