package pro.gravit.launcher.gui.core.service

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

class AvroraGameTicketsTest {
    @Test
    fun `issues a ticket bound to the selected server and client version`() {
        val expiresAt = OffsetDateTime.now().plusMinutes(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val request = java.util.concurrent.CompletableFuture<Triple<String, String, String>>()
        server.createContext("/api/v1/game/tickets") { exchange ->
            exchange.use {
                val json = exchange.requestBody.bufferedReader().use { it.readText() }
                request.complete(Triple(exchange.requestMethod, exchange.requestHeaders.getFirst("Authorization"), json))
                val response = """{"ticket":"opaque-ticket","expiresAt":"$expiresAt"}""".toByteArray()
                exchange.sendResponseHeaders(201, response.size.toLong())
                exchange.responseBody.write(response)
            }
        }
        server.start()
        try {
            val client = AvroraGameTickets("http://127.0.0.1:${server.address.port}")
            val ticket = client.issue("sample-access-token", "survival", 340, "1.2.3").get(5, TimeUnit.SECONDS)
            val (method, authorization, body) = request.get(5, TimeUnit.SECONDS)
            val json = JsonParser.parseString(body).asJsonObject
            assertEquals("POST", method)
            assertEquals("Bearer sample-access-token", authorization)
            assertEquals("survival", json["serverId"].asString)
            assertEquals(340, json["protocolVersion"].asInt)
            assertEquals("1.2.3", json["clientVersion"].asString)
            assertEquals("opaque-ticket", ticket.value)
            assertEquals(expiresAt, ticket.expiresAt)
        } finally {
            server.stop(0)
        }
    }
}
