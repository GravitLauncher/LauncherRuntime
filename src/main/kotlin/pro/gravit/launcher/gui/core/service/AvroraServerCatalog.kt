package pro.gravit.launcher.gui.core.service

import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture

class AvroraServerCatalog(origin: String) {
    private val endpoint = URI.create(origin).also {
        require(it.host != null && it.userInfo == null && it.query == null && it.fragment == null)
        require(it.path.isEmpty() || it.path == "/")
        require(it.scheme == "https" || it.scheme == "http" && it.host in setOf("localhost", "127.0.0.1", "[::1]"))
    }.resolve("/api/v1/servers")

    fun load(): CompletableFuture<Map<String, AvroraServerStatus>> =
        http.sendAsync(
            HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        ).thenApply { response ->
            response.body().use { body ->
                check(response.statusCode() == 200) { "Avrora catalog returned HTTP ${response.statusCode()}" }
                val bytes = body.readNBytes(262_145)
                check(bytes.size <= 262_144) { "Avrora catalog response too large" }
                Gson().fromJson(bytes.toString(Charsets.UTF_8), Array<AvroraServerStatus>::class.java)
                    .associateBy { it.serverId }
            }
        }

    private companion object {
        val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    }
}
