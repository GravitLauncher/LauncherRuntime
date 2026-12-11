package pro.gravit.launcher.gui.core.update

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.Executors

class ClientUpdateStaging internal constructor(
    private val plan: ClientDownloadPlan,
    private val transfer: (ClientManifestFile, Path) -> Unit,
) {
    constructor(verifier: ClientManifestVerifier) : this(verifier, client)

    internal constructor(
        verifier: ClientManifestVerifier,
        http: HttpClient,
        cacheRoot: Path = Path.of(System.getProperty("user.home"), ".avrora", "client-downloads"),
    ) : this(ClientDownloadPlan(verifier), cachedTransfer(http, cacheRoot))

    fun stage(root: Path, manifest: ClientManifest, channel: String): StagedClientFiles {
        val staged = linkedMapOf<ClientManifestFile, Path>()
        try {
            val required = plan.requiredFiles(root, manifest, channel)
            if (required.isNotEmpty()) {
                Executors.newFixedThreadPool(minOf(4, required.size)).use { workers ->
                    for (batch in required.chunked(4)) {
                        val files = batch.associateWith { file ->
                            Files.createTempFile("avrora-client-", ".tmp").also { staged[file] = it }
                        }
                        val downloads = files.map { (file, target) ->
                            CompletableFuture.runAsync({
                                transfer(file, target)
                                check(file.matchesContent(target)) { "Downloaded file does not match the client manifest" }
                            }, workers)
                        }
                        try {
                            CompletableFuture.allOf(*downloads.toTypedArray()).join()
                        } catch (failure: CompletionException) {
                            throw (failure.cause as? Exception ?: failure)
                        }
                    }
                }
            }
            return StagedClientFiles(staged)
        } catch (failure: Exception) {
            try {
                StagedClientFiles(staged).close()
            } catch (cleanup: java.io.IOException) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    private companion object {
        val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()

        fun cachedTransfer(http: HttpClient, cacheRoot: Path): (ClientManifestFile, Path) -> Unit {
            val cache = ClientDownloadCache(cacheRoot)
            return { file, target -> cache.download(file, target) { partial -> download(http, file, partial) } }
        }

        fun download(http: HttpClient, file: ClientManifestFile, target: Path) {
            try {
                fetch(http, file, target, Files.size(target))
            } catch (failure: IOException) {
                val received = Files.size(target)
                if (received >= file.size) throw failure
                fetch(http, file, target, received)
            }
        }

        private fun fetch(http: HttpClient, file: ClientManifestFile, target: Path, offset: Long) {
            val request = HttpRequest.newBuilder(URI.create(file.url)).timeout(Duration.ofMinutes(5)).GET()
            if (offset > 0) request.header("Range", "bytes=$offset-")
            http.send(request.build()) { info ->
                val append = info.statusCode() == 206 && offset > 0
                if (append) {
                    val expectedRange = "bytes $offset-${file.size - 1}/${file.size}"
                    check(info.headers().firstValue("Content-Range").orElse("") == expectedRange) {
                        "Client download returned an unexpected content range"
                    }
                } else {
                    check(info.statusCode() == 200) { "Client download returned HTTP ${info.statusCode()}" }
                }

                val mode = if (append) StandardOpenOption.APPEND else StandardOpenOption.TRUNCATE_EXISTING
                val sink = BodyHandlers.ofFile(target, StandardOpenOption.WRITE, mode, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                BodyHandlers.limiting(sink, if (append) file.size - offset else file.size).apply(info)
            }
            if (Files.size(target) < file.size) throw IOException("Client download ended before the signed file size")
        }
    }
}
