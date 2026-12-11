package pro.gravit.launcher.gui.core.service

import com.google.gson.Gson
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import java.util.concurrent.CompletableFuture

class AvroraNewsFeed(origin: String) {
    private val endpoint = URI.create(origin).also {
        require(it.host != null && it.userInfo == null && it.query == null && it.fragment == null)
        require(it.path.isEmpty() || it.path == "/")
        require(it.scheme == "https" || it.scheme == "http" && it.host in setOf("localhost", "127.0.0.1", "[::1]"))
    }

    fun load(page: Int): CompletableFuture<List<AvroraNewsItem>> {
        require(page >= 0)
        val request = HttpRequest.newBuilder(endpoint.resolve("/api/v1/news?page=$page"))
            .timeout(Duration.ofSeconds(5)).GET().build()
        return http.sendAsync(request, BodyHandlers.limiting(BodyHandlers.ofByteArray(), 2 * 1024 * 1024L))
            .thenApply {
                check(it.statusCode() == 200) { "Avrora news returned HTTP ${it.statusCode()}" }
                Gson().fromJson(it.body().toString(Charsets.UTF_8), Array<AvroraNewsItem>::class.java).toList()
            }
    }

    private companion object {
        val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    }
}
