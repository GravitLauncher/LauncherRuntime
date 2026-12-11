package pro.gravit.launcher.gui.core.service

import pro.gravit.launcher.core.api.features.ProfileFeatureAPI
import pro.gravit.launcher.runtime.client.ClientLauncherProcess

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object AvroraGameLaunch {
    private val startingBrokers = ConcurrentHashMap<ClientLauncherProcess, GameTicketBroker>()

    @JvmStatic
    fun clientLaunched(process: ClientLauncherProcess) {
        val broker = startingBrokers.remove(process) ?: return
        process.process.onExit().thenRun(broker::close)
    }
    @JvmStatic
    fun configure(process: ClientLauncherProcess, session: AvroraLauncherSession) {
        val profile = process.params.profile
        if (profile.getProperty("avrora.localForge") == "true") {
            require(profile.servers.size == 1 && profile.serverAddress == "127.0.0.1") {
                "Local Forge profile requires a single loopback server"
            }
            process.systemEnv["AVRORA_LOCAL_DEVELOPMENT"] = "true"
            return
        }
        val serverId = System.getProperty("avrora.catalog.profile.${profile.uuid}", profile.uuid.toString())
        val clientVersion = profile.getProperty("avrora.client.version")
        require(!clientVersion.isNullOrBlank()) { "Avrora profile requires avrora.client.version" }
        val host = profile.serverAddress
        val port = profile.serverPort
        require(!host.isNullOrBlank() && port in 1..65535) { "Avrora profile requires a game server address" }
        val protocol = profile.avroraGameProtocol()
        val reconnect = protocol == 78 || protocol == 79
        val broker = GameTicketBroker(reconnect) { session.issueTicket(serverId, protocol, clientVersion) }

        process.systemEnv.putAll(broker.start())
        startingBrokers.put(process, broker)?.close()
        CompletableFuture.delayedExecutor(60, TimeUnit.SECONDS).execute {
            if (startingBrokers.remove(process, broker)) broker.close()
        }
        process.systemEnv["AVRORA_GAME_TLS"] = "true"
        process.systemEnv["AVRORA_GAME_TICKET_HOST"] = host
        process.systemEnv["AVRORA_GAME_TICKET_PORT"] = port.toString()
    }
}

internal fun ProfileFeatureAPI.ClientProfile.avroraGameProtocol(): Int =
    when (getProperty("avrora.game.protocol")) {
        null, "340" -> 340
        "78" -> 78
        "79" -> 79
        else -> throw IllegalArgumentException("Unsupported Avrora game protocol")
    }
