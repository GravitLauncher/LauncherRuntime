package pro.gravit.launcher.gui.core.service

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

class AvroraServerCatalogTest {
    @Test
    fun loadsOnlineAndMaintenanceFromAvrora() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/servers") { exchange ->
            val json = """
                [{"serverId":"main","status":"ONLINE","playersOnline":12,"maxPlayers":50},
                 {"serverId":"test","status":"MAINTENANCE","playersOnline":null,
                  "maxPlayers":50,"maintenanceMessage":"Updating"}]
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, json.size.toLong())
            exchange.responseBody.use { it.write(json) }
        }
        server.start()
        try {
            val catalog = AvroraServerCatalog("http://127.0.0.1:${server.address.port}")
                .load().get(6, TimeUnit.SECONDS)
            assertEquals(12, catalog.getValue("main").playersOnline)
            assertEquals("MAINTENANCE", catalog.getValue("test").status)
            assertEquals("Updating", catalog.getValue("test").maintenanceMessage)
            assertNull(catalog.getValue("test").playersOnline)
        } finally {
            server.stop(0)
        }
    }
}
