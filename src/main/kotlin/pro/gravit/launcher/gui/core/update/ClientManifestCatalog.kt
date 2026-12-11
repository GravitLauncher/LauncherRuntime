package pro.gravit.launcher.gui.core.update

import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture

class ClientManifestCatalog(origin: String, private val verifier: ClientManifestVerifier) {
    private val backend = URI.create(origin).also {
        require(it.scheme == "https" && it.host != null && it.userInfo == null &&
            it.path in setOf("", "/") && it.query == null && it.fragment == null)
    }

    @JvmOverloads
    fun latest(channel: String, accessToken: String? = null): CompletableFuture<Optional<ClientManifest>> {
        require(channel in ClientManifestVerifier.channels)
        require(channel == "production" || !accessToken.isNullOrBlank()) { "Private client channels require an access token" }
        val request = HttpRequest.newBuilder(backend.resolve("/api/v1/client/manifest?channel=$channel"))
            .timeout(Duration.ofSeconds(10)).GET()
        if (accessToken != null) request.header("Authorization", "Bearer $accessToken")
        return http.sendAsync(request.build(), BodyHandlers.limiting(BodyHandlers.ofByteArray(), 25 * 1024 * 1024L))
            .thenApply {
                when (it.statusCode()) {
                    404 -> Optional.empty()
                    200 -> Optional.of(verifier.verify(
                        parseClientManifest(it.body().toString(Charsets.UTF_8)),
                        channel,
                    ))
                    else -> error("Client manifest catalog returned HTTP ${it.statusCode()}")
                }
            }
    }

    private companion object {
        val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    }
}


internal fun parseClientManifest(body: String): ClientManifest {
    val manifest = JsonParser.parseString(body).asJsonObject
    val files = manifest.getAsJsonArray("files")
    require(files.size() in 1..10_000) { "Invalid number of client manifest files" }
    return ClientManifest(
        UUID.fromString(manifest.get("releaseId").asString),
        manifest.get("formatVersion").asInt,
        manifest.get("version").asString,
        manifest.get("channel").asString,
        manifest.get("protocolVersion").asInt,
        manifest.get("minLauncherVersion").asString,
        files.map { entry ->
            val file = entry.asJsonObject
            ClientManifestFile(
                file.get("path").asString,
                file.get("size").asLong,
                file.get("sha256").asString,
                file.get("url").asString,
            )
        },
        manifest.get("signature").asString,
    )
}
