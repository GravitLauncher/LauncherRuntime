package pro.gravit.launcher.gui.core.service

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AvroraLauncherSessionTest {
    @Test
    fun `parallel ticket requests rotate an expired session once`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val refreshes = AtomicInteger()
        val issued = AtomicInteger()
        server.createContext("/api/v1/auth/login") {
            it.reply(200, """{"accessToken":"old","refreshToken":"refresh-old","tokenType":"Bearer"}""")
        }
        server.createContext("/api/v1/auth/refresh") {
            refreshes.incrementAndGet()
            it.reply(200, """{"accessToken":"new","refreshToken":"refresh-new","tokenType":"Bearer"}""")
        }
        server.createContext("/api/v1/game/tickets") {
            if (it.requestHeaders.getFirst("Authorization") == "Bearer new") {
                val value = issued.incrementAndGet()
                val expiresAt = OffsetDateTime.now().plusMinutes(1)
                it.reply(201, """{"ticket":"ticket-$value","expiresAt":"$expiresAt"}""")
            } else {
                it.reply(401, "{}")
            }
        }
        server.start()
        try {
            val session = AvroraLauncherSession("http://127.0.0.1:${server.address.port}")
            session.login("player", "sample-password").get(5, TimeUnit.SECONDS)
            val first = session.issueTicket("survival", 340, "1.2.3")
            val second = session.issueTicket("survival", 340, "1.2.3")
            val values = listOf(first, second).map { it.get(5, TimeUnit.SECONDS).value }.toSet()
            assertEquals(setOf("ticket-1", "ticket-2"), values)
            assertEquals(1, refreshes.get())
            assertEquals("new", session.accessToken())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `logout revokes the active session and clears it locally`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val credentials = java.util.concurrent.LinkedBlockingQueue<String>()
        server.createContext("/api/v1/auth/login") {
            it.reply(200, """{"accessToken":"active","refreshToken":"refresh-active","tokenType":"Bearer"}""")
        }
        server.createContext("/api/v1/auth/logout") { exchange ->
            exchange.use {
                credentials.add(exchange.requestHeaders.getFirst("Authorization") ?: "")
                exchange.sendResponseHeaders(204, -1)
            }
        }
        server.start()
        try {
            val session = AvroraLauncherSession("http://127.0.0.1:${server.address.port}")
            session.login("player", "sample-password").get(5, TimeUnit.SECONDS)
            val revoked = session.logout()
            assertEquals(null, session.accessToken())
            revoked.get(5, TimeUnit.SECONDS)
            assertEquals("Bearer active", credentials.remove())
            session.logout().get(5, TimeUnit.SECONDS)
            assertEquals(0, credentials.size)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `logout with expired access revokes the refresh session without rotating it`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val revoked = java.util.concurrent.LinkedBlockingQueue<String>()
        server.createContext("/api/v1/auth/login") {
            it.reply(200, """{"accessToken":"expired","refreshToken":"active-refresh","tokenType":"Bearer"}""")
        }
        server.createContext("/api/v1/auth/logout") { it.reply(401, "{}") }
        server.createContext("/api/v1/auth/revoke") { exchange ->
            exchange.use {
                val json = exchange.requestBody.bufferedReader().use { it.readText() }
                revoked.add(com.google.gson.JsonParser.parseString(json).asJsonObject["refreshToken"].asString)
                exchange.sendResponseHeaders(204, -1)
            }
        }
        server.start()
        try {
            val session = AvroraLauncherSession("http://127.0.0.1:${server.address.port}")
            session.login("player", "sample-password").get(5, TimeUnit.SECONDS)
            session.logout().get(5, TimeUnit.SECONDS)
            assertEquals(null, session.accessToken())
            assertEquals("active-refresh", revoked.remove())
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.reply(status: Int, json: String) = use {
        requestBody.use { it.readAllBytes() }
        val response = json.toByteArray()
        sendResponseHeaders(status, response.size.toLong())
        responseBody.write(response)
    }
}
