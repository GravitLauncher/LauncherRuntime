package pro.gravit.launcher.gui.core.service

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

class AvroraNewsFeedTest {
    @Test
    fun loadsRequestedPageAsPlainText() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/news") { exchange ->
            val json = if (exchange.requestURI.query == "page=1") {
                """[{"title":"Новости","body":"<b>Текст</b>","publishedAt":"2026-01-01T00:00:00Z"}]"""
            } else "[]"
            val body = json.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val feed = AvroraNewsFeed("http://127.0.0.1:${server.address.port}")
            assertEquals(emptyList<AvroraNewsItem>(), feed.load(0).get(6, TimeUnit.SECONDS))
            val item = feed.load(1).get(6, TimeUnit.SECONDS).single()
            assertEquals("Новости", item.title)
            assertEquals("<b>Текст</b>", item.body)
        } finally {
            server.stop(0)
        }
    }
}
