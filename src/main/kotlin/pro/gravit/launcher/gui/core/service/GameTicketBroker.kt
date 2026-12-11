package pro.gravit.launcher.gui.core.service

import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal class GameTicketBroker(
    private val allowReconnect: Boolean = false,
    private val issue: () -> CompletableFuture<AvroraGameTickets.Ticket>,
) : AutoCloseable {
    private val secret = ByteArray(32).also(SecureRandom()::nextBytes)
    private val listener = ServerSocket()
    private val activeConnection = AtomicReference<Socket>()

    fun start(): Map<String, String> {
        listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 4)
        val port = listener.localPort
        Thread.ofVirtual().name("avrora-game-ticket").start {
            try {
                listener.use { serve(it) }
            } finally {
                secret.fill(0)
            }
        }
        return mapOf(
            "AVRORA_GAME_TICKET_IPC_PORT" to port.toString(),
            "AVRORA_GAME_TICKET_IPC_SECRET" to Base64.getUrlEncoder().withoutPadding().encodeToString(secret),
        )
    }

    override fun close() {
        listener.close()
        activeConnection.getAndSet(null)?.close()
    }

    private fun serve(listener: ServerSocket) {
        val lifetime = if (allowReconnect) TimeUnit.HOURS.toNanos(24) else TimeUnit.MINUTES.toNanos(30)
        val deadline = System.nanoTime() + lifetime
        var attempts = 0
        var tokens = 8.0
        var refilledAt = System.nanoTime()
        while (!listener.isClosed) {
            val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remaining <= 0 || (!allowReconnect && attempts++ == 16)) return
            val connection = try {
                listener.soTimeout = remaining.toInt()
                listener.accept()
            } catch (_: IOException) {
                return
            }
            activeConnection.set(connection)
            try {
                connection.use { socket ->
                    if (listener.isClosed) return
                    val now = System.nanoTime()
                    if (now >= deadline) return
                    tokens = minOf(8.0, tokens + (now - refilledAt) / 250_000_000.0)
                    refilledAt = now
                    if (tokens < 1) return@use
                    tokens--
                    val supplied = try {
                        readCapability(socket, minOf(deadline, now + TimeUnit.SECONDS.toNanos(2)))
                    } catch (_: IOException) {
                        return@use
                    }
                    val valid = MessageDigest.isEqual(secret, supplied)
                    supplied.fill(0)
                    if (!valid || listener.isClosed) return@use
                    val timeLeft = minOf(deadline - System.nanoTime(), TimeUnit.SECONDS.toNanos(15))
                    if (timeLeft <= 0) return
                    try {
                        val ticket = issue().get(timeLeft, TimeUnit.NANOSECONDS)
                        if (!listener.isClosed) DataOutputStream(socket.getOutputStream()).writeUTF(ticket.value)
                    } catch (failure: Exception) {
                        val cause = (failure as? java.util.concurrent.ExecutionException)?.cause ?: failure
                        val detail = (cause as? AvroraApiException)?.let { "HTTP ${it.status}" } ?: cause.javaClass.simpleName
                        System.err.println("Avrora game ticket request failed: $detail")
                    }
                    if (!allowReconnect) return
                }
            } finally {
                activeConnection.compareAndSet(connection, null)
            }
        }
    }

    private fun readCapability(socket: Socket, deadline: Long): ByteArray {
        val input = socket.getInputStream()
        val supplied = ByteArray(secret.size)
        var offset = 0
        while (offset < supplied.size) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw IOException("Capability deadline exceeded")
            socket.soTimeout = maxOf(1, TimeUnit.NANOSECONDS.toMillis(remaining).toInt())
            val read = input.read(supplied, offset, supplied.size - offset)
            if (read < 0) throw IOException("Incomplete capability")
            offset += read
        }
        return supplied
    }
}
