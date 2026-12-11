package pro.gravit.launcher.gui.core.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.HexFormat

class LauncherUpdateVerifierTest {
    @TempDir
    lateinit var workingDirectory: Path

    @Test
    fun acceptsSignedUpdateAndRejectsTampering() {
        val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val base64 = Base64.getEncoder()
        val verifier = LauncherUpdateVerifier(base64.encodeToString(keys.public.encoded))
        val artifact = workingDirectory.resolve("launcher.jar")
        Files.writeString(artifact, "release fixture")
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(artifact)))
        val fields = listOf("1.2.0", "1.0.0", "windows", "x86_64", "https://updates.example.test/launcher.jar", digest, "Обновление")
        val bytes = fields.map { it.toByteArray(Charsets.UTF_8) }
        val prefix = "avrora-launcher-release-v1\u0000".toByteArray(Charsets.UTF_8)
        val payload = ByteBuffer.allocate(prefix.size + bytes.sumOf { 4 + it.size } + 1).put(prefix)
        bytes.forEach { payload.putInt(it.size).put(it) }
        payload.put(1)
        val signature = base64.encodeToString(Signature.getInstance("Ed25519").run {
            initSign(keys.private)
            update(payload.array())
            sign()
        })
        val release = LauncherRelease(fields[0], fields[1], fields[2], fields[3], fields[4], digest, fields[6], true, signature)

        val endpoint = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        endpoint.createContext("/api/v1/launcher/releases/latest") { exchange ->
            val response = when (exchange.requestURI.query) {
                "platform=windows&architecture=x86_64" -> release
                "platform=windows&architecture=aarch64" -> release.copy(architecture = "aarch64")
                else -> null
            }
            if (response == null) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            } else {
                val json = com.google.gson.Gson().toJson(response).toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, json.size.toLong())
                exchange.responseBody.use { it.write(json) }
            }
        }
        endpoint.start()
        try {
            val catalog = LauncherReleaseCatalog("http://127.0.0.1:${endpoint.address.port}", verifier)
            assertEquals(release, catalog.latest("windows", "x86_64").get(6, java.util.concurrent.TimeUnit.SECONDS).orElseThrow())
            org.junit.jupiter.api.Assertions.assertTrue(
                catalog.latest("linux", "x86_64").get(6, java.util.concurrent.TimeUnit.SECONDS).isEmpty,
            )
            val rejected = assertThrows<java.util.concurrent.ExecutionException> {
                catalog.latest("windows", "aarch64").get(6, java.util.concurrent.TimeUnit.SECONDS)
            }
            org.junit.jupiter.api.Assertions.assertTrue(rejected.cause is IllegalArgumentException)
        } finally {
            endpoint.stop(0)
        }

        assertEquals(fields[4], verifier.verifyManifest(release, "windows", "x86_64").toString())
        verifier.verifyArtifact(release, artifact, "windows", "x86_64")
        assertThrows<IllegalArgumentException> { verifier.verifyManifest(release.copy(mandatory = false), "windows", "x86_64") }
        assertThrows<IllegalArgumentException> { verifier.verifyManifest(release, "linux", "x86_64") }
        val downloader = LauncherUpdateDownload(verifier) { url, destination ->
            assertEquals(release.downloadUrl, url.toString())
            Files.copy(artifact, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        val download = downloader.download(release, "windows", "x86_64")
        try {
            assertEquals("release fixture", Files.readString(download))
        } finally {
            Files.deleteIfExists(download)
        }
        var rejectedPath: Path? = null
        val corrupted = LauncherUpdateDownload(verifier) { _, destination ->
            rejectedPath = destination
            Files.writeString(destination, "invalid bytes")
        }
        assertThrows<IllegalArgumentException> { corrupted.download(release, "windows", "x86_64") }
        org.junit.jupiter.api.Assertions.assertFalse(Files.exists(requireNotNull(rejectedPath)))

        val tlsKeyStore = workingDirectory.resolve("https.p12")
        val keytoolName = if (System.getProperty("os.name").startsWith("Windows")) "keytool.exe" else "keytool"
        val keytool = Path.of(System.getProperty("java.home"), "bin", keytoolName)
        val storePassword = "fixture-password"
        val keytoolProcess = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "local", "-keyalg", "EC",
            "-keystore", tlsKeyStore.toString(), "-storepass", storePassword, "-dname", "CN=localhost",
            "-ext", "SAN=ip:127.0.0.1", "-validity", "1",
        ).redirectErrorStream(true).start()
        org.junit.jupiter.api.Assertions.assertTrue(keytoolProcess.waitFor(15, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, keytoolProcess.exitValue(), keytoolProcess.inputStream.bufferedReader().use { it.readText() })
        val keyStore = java.security.KeyStore.getInstance(tlsKeyStore.toFile(), storePassword.toCharArray())
        val keyManagers = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm())
        keyManagers.init(keyStore, storePassword.toCharArray())
        val trustStore = java.security.KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setCertificateEntry("local", keyStore.getCertificate("local"))
        }
        val trustManagers = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
        trustManagers.init(trustStore)
        val https = com.sun.net.httpserver.HttpsServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        https.httpsConfigurator = com.sun.net.httpserver.HttpsConfigurator(javax.net.ssl.SSLContext.getInstance("TLS").apply {
            init(keyManagers.keyManagers, null, null)
        })
        https.createContext("/launcher.jar") { exchange ->
            val content = Files.readAllBytes(artifact)
            exchange.sendResponseHeaders(200, content.size.toLong())
            exchange.responseBody.use { it.write(content) }
        }
        val clientRanges = mutableListOf<String?>()
        https.createContext("/client.jar") { exchange ->
            val content = Files.readAllBytes(artifact)
            val split = content.size / 2
            val range = exchange.requestHeaders.getFirst("Range")
            val requestNumber = synchronized(clientRanges) {
                clientRanges.add(range)
                clientRanges.size
            }
            if (requestNumber == 2) {
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
                return@createContext
            }
            val body = if (range == null) content.copyOfRange(0, split) else content.copyOfRange(split, content.size)
            exchange.use {
                if (range != null) {
                    it.responseHeaders.set("Content-Range", "bytes $split-${content.size - 1}/${content.size}")
                }
                it.sendResponseHeaders(if (range == null) 200 else 206, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        https.start()
        try {
            val url = "https://127.0.0.1:${https.address.port}/launcher.jar"
            val signedFields = fields.toMutableList().apply { set(4, url) }.map { it.toByteArray(Charsets.UTF_8) }
            val httpsPayload = ByteBuffer.allocate(prefix.size + signedFields.sumOf { 4 + it.size } + 1).put(prefix)
            signedFields.forEach { httpsPayload.putInt(it.size).put(it) }
            val signedHttps = Signature.getInstance("Ed25519").run {
                initSign(keys.private)
                update(httpsPayload.put(1).array())
                base64.encodeToString(sign())
            }
            val httpsRelease = release.copy(downloadUrl = url, signature = signedHttps)
            verifyDownloadAfterTermination(https, trustStore, keys)
            verifyStartupUpdate(httpsRelease, trustStore, base64.encodeToString(keys.public.encoded))
            assertThrows<javax.net.ssl.SSLHandshakeException> {
                LauncherUpdateDownload(verifier).download(httpsRelease, "windows", "x86_64")
            }
            val client = java.net.http.HttpClient.newBuilder().sslContext(javax.net.ssl.SSLContext.getInstance("TLS").apply {
                init(null, trustManagers.trustManagers, null)
            }).build()
            val clientVerifier = ClientManifestVerifier(base64.encodeToString(keys.public.encoded))
            val asset = ClientManifestFile("mods/client.jar", Files.size(artifact), release.sha256, url.replace("launcher.jar", "client.jar"))
            val unsigned = ClientManifest(java.util.UUID.randomUUID(), 1, "1.2.0", "production", 340, "1.0.0", listOf(asset), "")
            val clientManifest = unsigned.copy(signature = Signature.getInstance("Ed25519").run {
                initSign(keys.private)
                update(unsigned.signingPayload())
                base64.encodeToString(sign())
            })
            val game = Files.createDirectory(workingDirectory.resolve("downloaded-client"))
            val cache = Files.createDirectory(workingDirectory.resolve("client-partials"))
            Files.write(cache.resolve("${asset.sha256}-${asset.size}.part"), ByteArray(asset.size.toInt()))
            assertThrows<java.io.IOException> {
                ClientUpdateStaging(clientVerifier, client, cache).stage(game, clientManifest, "production")
            }
            ClientUpdateStaging(clientVerifier, client, cache).stage(game, clientManifest, "production").use { staged ->
                ClientUpdateInstaller(clientVerifier).install(game, clientManifest, "production", staged)
            }
            assertEquals("release fixture", Files.readString(game.resolve(asset.path)))
            val range = "bytes=${Files.size(artifact) / 2}-"
            assertEquals(listOf(null, range, range), synchronized(clientRanges) { clientRanges.toList() })

            val httpsArtifact = LauncherUpdateDownload(verifier, client).download(httpsRelease, "windows", "x86_64")
            try {
                assertEquals("release fixture", Files.readString(httpsArtifact))
            } finally {
                Files.deleteIfExists(httpsArtifact)
            }
        } finally {
            https.stop(0)
        }

        val installed = workingDirectory.resolve("installed-launcher.jar")
        Files.writeString(installed, "previous release")
        val manifestBytes = com.google.gson.Gson().toJson(release).toByteArray(Charsets.UTF_8)
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val javaBin = Path.of(System.getProperty("java.home"), "bin", "java.exe")
        val exitedLauncher = ProcessBuilder(javaBin.toString(), "-version").redirectErrorStream(true).start()
        val launcherStart = exitedLauncher.info().startInstant().orElse(java.time.Instant.EPOCH)
        org.junit.jupiter.api.Assertions.assertTrue(exitedLauncher.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
        val updater = ProcessBuilder(
            javaBin.toString(), "-jar", requireNotNull(System.getProperty("avrora.test.updaterJar")),
            exitedLauncher.pid().toString(), launcherStart.toString(), "-",
            artifact.toString(), installed.toString(),
        ).redirectErrorStream(true).apply {
            environment()["AVRORA_LAUNCHER_PUBLIC_KEY"] = base64.encodeToString(keys.public.encoded)
        }.start()
        updater.outputStream.use { it.write(manifestBytes) }
        org.junit.jupiter.api.Assertions.assertTrue(updater.waitFor(10, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, updater.exitValue(), updater.inputStream.bufferedReader().use { it.readText() })
        assertEquals("release fixture", Files.readString(installed))

        val installer = LauncherUpdateInstaller(verifier)
        installer.install(release, artifact, installed, "windows", "x86_64")
        assertEquals("release fixture", Files.readString(installed))

        Files.writeString(artifact, "tampered bytes")
        assertThrows<IllegalArgumentException> { installer.install(release, artifact, installed, "windows", "x86_64") }
        assertEquals("release fixture", Files.readString(installed))
        assertThrows<IllegalArgumentException> { installer.install(release, installed, installed, "windows", "x86_64") }
        assertThrows<IllegalArgumentException> { verifier.verifyArtifact(release, artifact, "windows", "x86_64") }
    }

    private fun verifyStartupUpdate(release: LauncherRelease, trust: java.security.KeyStore, publicKey: String) {
        if (LauncherTarget.current() != LauncherTarget(release.platform, release.architecture)) return
        val password = "fixture-password"
        val trustPath = workingDirectory.resolve("startup-trust.p12")
        Files.newOutputStream(trustPath).use { trust.store(it, password.toCharArray()) }
        val manifest = com.google.gson.Gson().toJson(release).toByteArray(Charsets.UTF_8)
        val catalog = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        catalog.createContext("/api/v1/launcher/releases/latest") { exchange ->
            exchange.use {
                val expectedQuery = "platform=${release.platform}&architecture=${release.architecture}"
                it.sendResponseHeaders(if (it.requestURI.query == expectedQuery) 200 else 400, manifest.size.toLong())
                it.responseBody.write(manifest)
            }
        }
        catalog.start()
        try {
            val installed = workingDirectory.resolve("startup-launcher.jar")
            Files.writeString(installed, "previous release")
            val program = workingDirectory.resolve("UpdateStartupProbe.java")
            Files.writeString(program, """
                import java.nio.file.Path;
                import pro.gravit.launcher.gui.core.update.LauncherStartupUpdate;
                class UpdateStartupProbe {
                    public static void main(String[] args) throws Exception {
                        boolean scheduled = LauncherStartupUpdate.scheduleIfConfigured(Path.of(args[0]));
                        if (scheduled != Boolean.parseBoolean(args[1])) throw new AssertionError("Unexpected update decision");
                    }
                }
            """.trimIndent())
            val classpath = listOf(LauncherStartupUpdate::class.java, com.google.gson.Gson::class.java, Unit::class.java)
                .joinToString(java.io.File.pathSeparator) { Path.of(it.protectionDomain.codeSource.location.toURI()).toString() }
            val javaBin = Path.of(System.getProperty("java.home"), "bin", "java.exe")
            val output = workingDirectory.resolve("startup-updater.log")
            fun run(expected: Boolean) {
                val process = ProcessBuilder(javaBin.toString(), "-cp", classpath, program.toString(), installed.toString(), expected.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(output.toFile()))
                    .apply {
                        environment()["AVRORA_BACKEND_URL"] = "http://127.0.0.1:${catalog.address.port}"
                        environment()["AVRORA_LAUNCHER_PUBLIC_KEY"] = publicKey
                        environment()["AVRORA_LAUNCHER_UPDATER_JAR"] = requireNotNull(System.getProperty("avrora.test.updaterJar"))
                        environment()["JAVA_TOOL_OPTIONS"] = "-Djavax.net.ssl.trustStore=\"$trustPath\" -Djavax.net.ssl.trustStorePassword=$password"
                    }.start()
                try {
                    org.junit.jupiter.api.Assertions.assertTrue(process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS))
                    assertEquals(0, process.exitValue(), Files.readString(output))
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                }
            }
            run(true)
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15)
            while (Files.readString(installed) != "release fixture" && System.nanoTime() < deadline) Thread.sleep(25)
            assertEquals("release fixture", Files.readString(installed), Files.readString(output))
            run(false)
        } finally {
            catalog.stop(0)
        }
    }

    private fun verifyDownloadAfterTermination(
        https: com.sun.net.httpserver.HttpsServer,
        trust: java.security.KeyStore,
        keys: java.security.KeyPair,
    ) {
        val content = ByteArray(128 * 1024) { (it % 251).toByte() }
        val split = content.size / 2
        val releaseInterruptedRequest = java.util.concurrent.CountDownLatch(1)
        val ranges = java.util.concurrent.LinkedBlockingQueue<String>()
        https.createContext("/interrupted.jar") { exchange ->
            exchange.use {
                val range = it.requestHeaders.getFirst("Range")
                if (range == null) {
                    it.sendResponseHeaders(200, content.size.toLong())
                    it.responseBody.write(content, 0, split)
                    it.responseBody.flush()
                    releaseInterruptedRequest.await(20, java.util.concurrent.TimeUnit.SECONDS)
                } else {
                    ranges.add(range)
                    it.responseHeaders.set("Content-Range", "bytes $split-${content.lastIndex}/${content.size}")
                    it.sendResponseHeaders(206, (content.size - split).toLong())
                    it.responseBody.write(content, split, content.size - split)
                }
            }
        }

        val tempHome = Files.createDirectory(workingDirectory.resolve("download-home"))
        val game = Files.createDirectory(workingDirectory.resolve("interrupted-game"))
        val manifestPath = workingDirectory.resolve("interrupted-manifest.json")
        val trustPath = workingDirectory.resolve("download-trust.p12")
        Files.newOutputStream(trustPath).use { trust.store(it, "fixture-password".toCharArray()) }
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content))
        val asset = ClientManifestFile("mods/client.jar", content.size.toLong(), digest,
            "https://127.0.0.1:${https.address.port}/interrupted.jar")
        val unsigned = ClientManifest(java.util.UUID.randomUUID(), 1, "1.2.0", "production", 340, "1.0.0", listOf(asset), "")
        val signature = Signature.getInstance("Ed25519").run {
            initSign(keys.private)
            update(unsigned.signingPayload())
            Base64.getEncoder().encodeToString(sign())
        }
        Files.writeString(manifestPath, com.google.gson.Gson().toJson(unsigned.copy(signature = signature)))
        val probe = workingDirectory.resolve("DownloadProbe.java")
        Files.writeString(probe, """
            import java.nio.file.*;
            import com.google.gson.Gson;
            import pro.gravit.launcher.gui.core.update.*;
            class DownloadProbe {
                public static void main(String[] args) throws Exception {
                    var manifest = new Gson().fromJson(Files.readString(Path.of(args[0])), ClientManifest.class);
                    var root = Path.of(args[1]);
                    var verifier = new ClientManifestVerifier(args[2]);
                    try (var staged = new ClientUpdateStaging(verifier).stage(root, manifest, "production")) {
                        new ClientUpdateInstaller(verifier).install(root, manifest, "production", staged);
                    }
                }
            }
        """.trimIndent())
        val classpath = listOf(ClientUpdateStaging::class.java, com.google.gson.Gson::class.java, Unit::class.java)
            .joinToString(java.io.File.pathSeparator) { Path.of(it.protectionDomain.codeSource.location.toURI()).toString() }
        val javaBin = Path.of(System.getProperty("java.home"), "bin", if (LauncherTarget.current().platform == "windows") "java.exe" else "java")
        val output = workingDirectory.resolve("interrupted-download.log")
        fun start() = ProcessBuilder(javaBin.toString(), "-Duser.home=$tempHome", "-Djavax.net.ssl.trustStore=$trustPath",
            "-Djavax.net.ssl.trustStorePassword=fixture-password", "-cp", classpath, probe.toString(),
            manifestPath.toString(), game.toString(), Base64.getEncoder().encodeToString(keys.public.encoded))
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(output.toFile())).start()

        val partial = tempHome.resolve(".avrora/client-downloads/$digest-${asset.size}.part")
        val first = start()
        try {
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(12)
            while (first.isAlive && (!Files.exists(partial) || Files.size(partial) < split) && System.nanoTime() < deadline) {
                Thread.sleep(25)
            }
            org.junit.jupiter.api.Assertions.assertTrue(first.isAlive, Files.readString(output))
            assertEquals(split.toLong(), Files.size(partial))
            org.junit.jupiter.api.Assertions.assertFalse(Files.exists(game.resolve(asset.path)))
        } finally {
            first.destroyForcibly()
            try {
                org.junit.jupiter.api.Assertions.assertTrue(first.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
            } finally {
                releaseInterruptedRequest.countDown()
            }
        }
        val restarted = start()
        try {
            org.junit.jupiter.api.Assertions.assertTrue(restarted.waitFor(15, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0, restarted.exitValue(), Files.readString(output))
        } finally {
            if (restarted.isAlive) restarted.destroyForcibly()
        }
        assertEquals(listOf("bytes=$split-"), ranges.toList())
        org.junit.jupiter.api.Assertions.assertArrayEquals(content, Files.readAllBytes(game.resolve(asset.path)))
        org.junit.jupiter.api.Assertions.assertFalse(Files.exists(partial))
    }}
