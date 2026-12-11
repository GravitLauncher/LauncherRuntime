package pro.gravit.launcher.gui.core.service

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture

internal class AvroraJsonClient(origin: String) {
    private val base = URI.create(origin).also {
        require(it.host != null && it.userInfo == null && it.query == null && it.fragment == null)
        require(it.path.isEmpty() || it.path == "/")
        require(it.scheme == "https" || it.scheme == "http" && it.host in setOf("localhost", "127.0.0.1", "[::1]"))
    }

    fun post(
        path: String,
        payload: Any,
        expectedStatus: Int,
        accessToken: String? = null,
    ): CompletableFuture<JsonObject> =
        send(path, payload, expectedStatus, accessToken).thenApply { body ->
            gson.fromJson(body.toString(Charsets.UTF_8), JsonObject::class.java)
        }

    fun postNoContent(path: String, payload: Any, accessToken: String? = null): CompletableFuture<Unit> =
        send(path, payload, 204, accessToken).thenApply { Unit }

    private fun send(
        path: String,
        payload: Any,
        expectedStatus: Int,
        accessToken: String?,
    ): CompletableFuture<ByteArray> {
        val request = HttpRequest.newBuilder(base.resolve(path))
            .timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(payload)))
            .apply { accessToken?.let { header("Authorization", "Bearer $it") } }
            .build()

        val handler = HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), 8192)
        return http.sendAsync(request, handler).thenApply { response ->
            if (response.statusCode() != expectedStatus) throw AvroraApiException(response.statusCode())
            response.body()
        }
    }

    private companion object {
        val gson = Gson()
        val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    }
}
