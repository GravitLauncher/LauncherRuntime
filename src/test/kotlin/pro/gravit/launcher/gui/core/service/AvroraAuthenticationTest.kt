package pro.gravit.launcher.gui.core.service

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AvroraAuthenticationTest {
    @Test
    fun `registers resends and verifies an Avrora account`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = LinkedBlockingQueue<Pair<String, String>>()
        server.createContext("/api/v1/auth/") { exchange ->
            exchange.use {
                assertEquals("POST", exchange.requestMethod)
                requests.add(exchange.requestURI.path to exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                exchange.sendResponseHeaders(204, -1)
            }
        }
        server.start()
        try {
            val api = AvroraAuthentication("http://127.0.0.1:${server.address.port}")
            val email = "player@example.test"
            api.register("Player", email, "sample-password").get(5, TimeUnit.SECONDS)
            api.resendVerification(email).get(5, TimeUnit.SECONDS)
            api.verifyEmail("verification-code").get(5, TimeUnit.SECONDS)
            val expected = listOf(
                "/api/v1/auth/register" to mapOf("username" to "Player", "email" to email, "password" to "sample-password"),
                "/api/v1/auth/email/resend" to mapOf("email" to email),
                "/api/v1/auth/email/verify" to mapOf("token" to "verification-code"),
            )
            for ((path, fields) in expected) {
                val (actualPath, body) = requests.remove()
                assertEquals(path, actualPath)
                val json = JsonParser.parseString(body).asJsonObject
                assertEquals(fields, json.entrySet().associate { it.key to it.value.asString })
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `exchanges credentials and rotates the refresh token`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = LinkedBlockingQueue<Pair<String, String>>()
        server.createContext("/api/v1/auth/") { exchange ->
            exchange.use {
                val path = exchange.requestURI.path
                requests.add(path to exchange.requestBody.bufferedReader().use { it.readText() })
                val suffix = if (path.endsWith("login")) 1 else 2
                val response = """{"accessToken":"access-$suffix","refreshToken":"refresh-$suffix","tokenType":"Bearer"}"""
                    .toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.write(response)
            }
        }
        server.start()
        try {
            val api = AvroraAuthentication("http://127.0.0.1:${server.address.port}")
            val original = api.login("player", "sample-password").get(5, TimeUnit.SECONDS)
            val rotated = api.refresh(original.refreshToken).get(5, TimeUnit.SECONDS)
            val (login, loginBody) = requests.remove()
            val (refresh, refreshBody) = requests.remove()
            assertEquals("/api/v1/auth/login", login)
            assertEquals("player", JsonParser.parseString(loginBody).asJsonObject["username"].asString)
            assertEquals("/api/v1/auth/refresh", refresh)
            assertEquals("refresh-1", JsonParser.parseString(refreshBody).asJsonObject["refreshToken"].asString)
            assertEquals("access-2", rotated.accessToken)
            assertEquals("refresh-2", rotated.refreshToken)
        } finally {
            server.stop(0)
        }
    }
}
