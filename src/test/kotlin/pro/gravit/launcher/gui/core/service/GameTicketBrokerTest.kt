package pro.gravit.launcher.gui.core.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.DataInputStream
import java.io.EOFException
import java.net.Socket
import java.time.OffsetDateTime
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger

class GameTicketBrokerTest {
    @Test
    fun `reconnect gets fresh tickets and survives an issuance failure`() {
        val issued = AtomicInteger()
        GameTicketBroker(allowReconnect = true) {
            val attempt = issued.incrementAndGet()
            if (attempt == 2) CompletableFuture.failedFuture(IllegalStateException("temporary failure"))
            else CompletableFuture.completedFuture(AvroraGameTickets.Ticket(attempt.toString(), OffsetDateTime.now().plusMinutes(1)))
        }.use { broker ->
            val handle = broker.start()
            val port = handle.getValue("AVRORA_GAME_TICKET_IPC_PORT").toInt()
            val secret = Base64.getUrlDecoder().decode(handle.getValue("AVRORA_GAME_TICKET_IPC_SECRET"))
            fun readTicket(): String = Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2_000
                socket.getOutputStream().write(secret)
                DataInputStream(socket.getInputStream()).readUTF()
            }

            assertEquals("1", readTicket())
            assertThrows(EOFException::class.java) { readTicket() }
            assertEquals("3", readTicket())
            broker.close()
            assertThrows(java.net.ConnectException::class.java) { readTicket() }
        }
    }

    @Test
    fun `issues once after a valid loopback capability`() {
        val issued = AtomicInteger()
        val handle = GameTicketBroker {
            issued.incrementAndGet()
            CompletableFuture.completedFuture(AvroraGameTickets.Ticket("A".repeat(43), OffsetDateTime.now().plusMinutes(1)))
        }.start()

        fun readTicket(secret: ByteArray): String =
            Socket("127.0.0.1", handle.getValue("AVRORA_GAME_TICKET_IPC_PORT").toInt()).use { socket ->
                socket.soTimeout = 2_000
                socket.getOutputStream().write(secret)
                DataInputStream(socket.getInputStream()).readUTF()
            }

        assertThrows(EOFException::class.java) { readTicket(ByteArray(32)) }
        assertEquals(0, issued.get())
        val secret = Base64.getUrlDecoder().decode(handle.getValue("AVRORA_GAME_TICKET_IPC_SECRET"))
        assertEquals("A".repeat(43), readTicket(secret))
        assertEquals(1, issued.get())
    }
}
