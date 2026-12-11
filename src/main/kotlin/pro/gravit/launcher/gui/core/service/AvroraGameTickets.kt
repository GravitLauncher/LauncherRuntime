package pro.gravit.launcher.gui.core.service

import java.time.OffsetDateTime
import java.util.concurrent.CompletableFuture

class AvroraGameTickets(origin: String) {
    private val api = AvroraJsonClient(origin)

    class Ticket(val value: String, val expiresAt: OffsetDateTime)

    fun issue(
        accessToken: String,
        serverId: String,
        protocolVersion: Int,
        clientVersion: String,
    ): CompletableFuture<Ticket> {
        require(accessToken.isNotBlank())
        val request = mapOf("serverId" to serverId, "protocolVersion" to protocolVersion, "clientVersion" to clientVersion)
        return api.post("/api/v1/game/tickets", request, 201, accessToken).thenApply { json ->
            val ticket = json.getAsJsonPrimitive("ticket")
            val expiresAt = OffsetDateTime.parse(json.getAsJsonPrimitive("expiresAt").asString)
            check(ticket.isString && ticket.asString.isNotBlank() && expiresAt.isAfter(OffsetDateTime.now())) {
                "Invalid Avrora Game Ticket response"
            }
            Ticket(ticket.asString, expiresAt)
        }
    }

}
