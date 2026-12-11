package pro.gravit.launcher.gui.core.service

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

class AvroraLauncherSession(origin: String) {
    private val authentication = AvroraAuthentication(origin)
    private val tickets = AvroraGameTickets(origin)
    private var generation = 0L
    private var tokens: AvroraAuthentication.Tokens? = null
    private var refreshing: CompletableFuture<AvroraAuthentication.Tokens>? = null

    @Synchronized
    fun login(username: String, password: String): CompletableFuture<Void> {
        clear()
        val attempt = generation
        return authentication.login(username, password).thenAccept { authenticated ->
            synchronized(this) {
                check(generation == attempt) { "Avrora login was replaced" }
                tokens = authenticated
            }
        }
    }

    @Synchronized
    fun accessToken(): String? = tokens?.accessToken

    @Synchronized
    fun issueTicket(serverId: String, protocolVersion: Int, clientVersion: String): CompletableFuture<AvroraGameTickets.Ticket> {
        val active = tokens ?: return CompletableFuture.failedFuture(IllegalStateException("Sign in to Avrora again"))
        val attempt = generation
        return tickets.issue(active.accessToken, serverId, protocolVersion, clientVersion)
            .exceptionallyCompose { failure ->
                val cause = (failure as? CompletionException)?.cause ?: failure
                if ((cause as? AvroraApiException)?.status != 401) {
                    CompletableFuture.failedFuture(cause)
                } else {
                    refreshAfterUnauthorized(attempt, active).thenCompose {
                        tickets.issue(it.accessToken, serverId, protocolVersion, clientVersion)
                    }
                }
            }.thenApply { ticket ->
                synchronized(this) {
                    check(generation == attempt) { "Avrora session was replaced" }
                    ticket
                }
            }
    }

    @Synchronized
    private fun refreshAfterUnauthorized(
        attempt: Long,
        rejected: AvroraAuthentication.Tokens,
    ): CompletableFuture<AvroraAuthentication.Tokens> {
        val active = tokens
        if (generation != attempt || active == null) {
            return CompletableFuture.failedFuture(IllegalStateException("Sign in to Avrora again"))
        }
        if (active !== rejected) return CompletableFuture.completedFuture(active)
        refreshing?.let { return it }

        val result = authentication.refresh(active.refreshToken)
        val shared = CompletableFuture<AvroraAuthentication.Tokens>()
        refreshing = shared
        result.whenComplete { updated, failure ->
            synchronized(this) {
                if (generation != attempt) {
                    shared.completeExceptionally(IllegalStateException("Avrora session was replaced"))
                } else if (failure != null) {
                    clear()
                    shared.completeExceptionally(failure)
                } else {
                    tokens = updated
                    refreshing = null
                    shared.complete(updated)
                }
            }
        }
        return shared
    }

    @Synchronized
    fun logout(): CompletableFuture<Unit> {
        val active = tokens
        clear()
        if (active == null) return CompletableFuture.completedFuture(Unit)
        return authentication.logout(active.accessToken).exceptionallyCompose { failure ->
            val cause = (failure as? CompletionException)?.cause ?: failure
            if ((cause as? AvroraApiException)?.status == 401) authentication.revoke(active.refreshToken)
            else CompletableFuture.failedFuture(cause)
        }
    }

    @Synchronized
    fun clear() {
        generation++
        tokens = null
        refreshing = null
    }

    companion object {
        @JvmStatic
        fun fromEnvironment(): AvroraLauncherSession? =
            AvroraAuthentication.configuredOrigin()?.let(::AvroraLauncherSession)
    }
}
