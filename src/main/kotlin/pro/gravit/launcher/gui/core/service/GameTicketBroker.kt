package pro.gravit.launcher.gui.core.service

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal class GameTicketBroker(
    private val allowReconnect: Boolean = false,
    private val issue: () -> CompletableFuture<AvroraGameTickets.Ticket>,
) : AutoCloseable {
    private val secret = ByteArray(32).also(SecureRandom()::nextBytes)
    private val listener = ServerSocket()

    fun start(): Map<String, String> {
        listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 4)
        val port = listener.localPort
        Thread.ofVirtual().name("avrora-game-ticket").start {
            listener.use { serve(it) }
        }
        return mapOf(
            "AVRORA_GAME_TICKET_IPC_PORT" to port.toString(),
            "AVRORA_GAME_TICKET_IPC_SECRET" to Base64.getUrlEncoder().withoutPadding().encodeToString(secret),
        )
    }

    override fun close() {
        listener.close()
    }

    private fun serve(listener: ServerSocket) {
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(30)
        var attempts = 0
        while (!listener.isClosed) {
            if (!allowReconnect) {
                val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (remaining <= 0 || attempts++ == 16) return
                listener.soTimeout = remaining.toInt()
            }
            val connection = try {
                listener.accept()
            } catch (_: IOException) {
                return
            }
            connection.use { socket ->
                socket.soTimeout = 2_000
                val supplied = try {
                    DataInputStream(socket.getInputStream()).readNBytes(secret.size)
                } catch (_: IOException) {
                    return@use
                }
                if (!MessageDigest.isEqual(secret, supplied)) return@use
                try {
                    val ticket = issue().get(15, TimeUnit.SECONDS)
                    DataOutputStream(socket.getOutputStream()).writeUTF(ticket.value)
                } catch (failure: Exception) {
                    val cause = (failure as? java.util.concurrent.ExecutionException)?.cause ?: failure
                    val detail = (cause as? AvroraApiException)?.let { "HTTP ${it.status}" } ?: cause.javaClass.simpleName
                    System.err.println("Avrora game ticket request failed: $detail")
                }
                if (!allowReconnect) return
            }
        }
    }
}
