package pro.gravit.launcher.gui.core.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.UUID

class ClientManifestVerifierTest {
    @org.junit.jupiter.api.io.TempDir
    lateinit var root: java.nio.file.Path

    @Test
    fun plansOnlyMissingOrChangedManagedFiles() {
        val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val base64 = Base64.getEncoder()
        val planner = ClientDownloadPlan(ClientManifestVerifier(base64.encodeToString(keys.public.encoded)))
        val bytes = "expected".toByteArray()
        val hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
        fun file(path: String) = ClientManifestFile(path, bytes.size.toLong(), hash, "https://cdn.example.test/file")
        val verified = file("client.jar")
        val changed = file("mods/changed.jar")
        val absent = file("assets/missing.bin")
        java.nio.file.Files.write(root.resolve(verified.path), bytes)
        java.nio.file.Files.createDirectory(root.resolve("mods"))
        java.nio.file.Files.writeString(root.resolve(changed.path), "tampered")
        java.nio.file.Files.writeString(root.resolve("options.txt"), "custom")
        fun signed(files: List<ClientManifestFile>): ClientManifest {
            val manifest = ClientManifest(UUID.randomUUID(), 1, "1.2.0", "production", 340, "1.0.0", files, "")
            val signature = Signature.getInstance("Ed25519").run {
                initSign(keys.private)
                update(manifest.signingPayload())
                base64.encodeToString(sign())
            }
            return manifest.copy(signature = signature)
        }

        assertEquals(listOf(changed, absent), planner.requiredFiles(root, signed(listOf(verified, changed, absent)), "production"))
        val manifest = signed(listOf(verified, changed, absent))
        val downloaded = java.util.concurrent.ConcurrentLinkedQueue<ClientManifestFile>()
        val staged = ClientUpdateStaging(planner) { file, target ->
            downloaded += file
            java.nio.file.Files.write(target, bytes)
        }.stage(root, manifest, "production")
        staged.use {
            assertEquals(setOf(changed, absent), downloaded.toSet())
            assertEquals(setOf(changed, absent), it.files.keys)
            assertEquals("tampered", java.nio.file.Files.readString(root.resolve(changed.path)))
        }
        org.junit.jupiter.api.Assertions.assertTrue(staged.files.values.none { java.nio.file.Files.exists(it) })

        val failedPaths = java.util.concurrent.ConcurrentLinkedQueue<java.nio.file.Path>()
        val corrupt = ClientUpdateStaging(planner) { file, target ->
            failedPaths.add(target)
            java.nio.file.Files.write(target, if (file == changed) bytes else "bad".toByteArray())
        }
        assertThrows<IllegalStateException> { corrupt.stage(root, manifest, "production") }
        assertEquals(2, failedPaths.size)
        org.junit.jupiter.api.Assertions.assertTrue(failedPaths.none { java.nio.file.Files.exists(it) })
        val parallelFiles = (1..5).map { file("parallel-$it.bin") }
        val started = java.util.concurrent.CountDownLatch(4)
        val active = java.util.concurrent.atomic.AtomicInteger()
        val maximum = java.util.concurrent.atomic.AtomicInteger()
        ClientUpdateStaging(planner) { _, target ->
            val count = active.incrementAndGet()
            maximum.accumulateAndGet(count, ::maxOf)
            try {
                started.countDown()
                check(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
                java.nio.file.Files.write(target, bytes)
            } finally {
                active.decrementAndGet()
            }
        }.stage(root, signed(parallelFiles), "production").use {
            assertEquals(5, it.files.size)
            assertEquals(4, maximum.get())
        }

        val ready = ClientUpdateStaging(planner) { _, target -> java.nio.file.Files.write(target, bytes) }
        ready.stage(root, manifest, "production").use { prepared ->
            var moves = 0
            val installer = ClientUpdateInstaller(planner) { source, target ->
                if (++moves == 2) throw java.io.IOException("Simulated replacement failure")
                java.nio.file.Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            assertThrows<java.io.IOException> { installer.install(root, manifest, "production", prepared) }
            assertEquals("tampered", java.nio.file.Files.readString(root.resolve(changed.path)))
            org.junit.jupiter.api.Assertions.assertFalse(java.nio.file.Files.exists(root.resolve(absent.path)))
        }
        ready.stage(root, manifest, "production").use { prepared ->
            ClientUpdateInstaller(ClientManifestVerifier(base64.encodeToString(keys.public.encoded)))
                .install(root, manifest, "production", prepared)
        }
        assertEquals(emptyList<ClientManifestFile>(), planner.requiredFiles(root, manifest, "production"))
        val release = AvroraClientRelease.VerifiedRelease(manifest, ClientManifestVerifier(base64.encodeToString(keys.public.encoded)))
        release.verifyRoot(root)
        java.nio.file.Files.writeString(root.resolve(changed.path), "tampered")
        assertThrows<IllegalStateException> { release.verifyRoot(root) }
        assertEquals("custom", java.nio.file.Files.readString(root.resolve("options.txt")))
        assertThrows<IllegalArgumentException> {
            planner.requiredFiles(root, signed(listOf(file("options.txt/child"))), "production")
        }
    }
    @Test
    fun verifiesBackendWireFormatAndRejectsTamperedOrUnsafeManifests() {
        val keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val base64 = Base64.getEncoder()
        val verifier = ClientManifestVerifier(base64.encodeToString(keys.public.encoded))
        val file = ClientManifestFile("client.jar", 10, "ab".repeat(32), "https://cdn.example.test/client.jar")
        val id = UUID.fromString("93cb685d-230b-4489-a6f5-ef8aecc968b3")
        val manifest = ClientManifest(id, 1, "1.2.0", "testing", 78, "1.0.0", listOf(file), "")
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { output ->
            fun field(value: String) {
                val bytes = value.toByteArray(Charsets.UTF_8)
                output.writeInt(bytes.size)
                output.write(bytes)
            }
            output.write("avrora-client-release-v1\u0000".toByteArray(Charsets.UTF_8))
            field(id.toString())
            field("1.2.0")
            field("testing")
            output.writeInt(78)
            field("1.0.0")
            output.writeInt(1)
            field("client.jar")
            output.writeLong(10)
            field("ab".repeat(32))
            field("https://cdn.example.test/client.jar")
        }
        val signature = base64.encodeToString(Signature.getInstance("Ed25519").run {
            initSign(keys.private)
            update(buffer.toByteArray())
            sign()
        })
        val signed = parseClientManifest(
            """
            {"releaseId":"$id","formatVersion":1,"version":"1.2.0","channel":"testing","protocolVersion":78,
             "minLauncherVersion":"1.0.0","signature":"$signature",
             "files":[{"path":"client.jar","size":10,"sha256":"${file.sha256}","url":"${file.url}"}]}
            """.trimIndent(),
        )
        assertEquals(manifest.copy(signature = signature), verifier.verify(signed, "testing"))
        AvroraClientRelease.checkRelease(signed, "testing", "1.2.0", 78)
        assertThrows<IllegalStateException> { AvroraClientRelease.checkRelease(signed, "testing", "1.2.0", 340) }
        assertThrows<IllegalStateException> { AvroraClientRelease.checkRelease(signed, "testing", "1.1.0", 78) }
        assertThrows<IllegalStateException> { AvroraClientRelease.checkRelease(signed.copy(protocolVersion = 341), "testing", "1.2.0", 78) }
        assertThrows<IllegalStateException> { AvroraClientRelease.checkRelease(null, "testing", "1.2.0", 78) }
        assertThrows<IllegalArgumentException> { verifier.verify(signed.copy(protocolVersion = 340), "testing") }
        assertThrows<IllegalArgumentException> { verifier.verify(signed, "production") }
        assertThrows<IllegalArgumentException> { verifier.verify(signed.copy(formatVersion = 2), "testing") }
        assertThrows<IllegalArgumentException> { verifier.verify(signed.copy(files = listOf(file.copy(path = "../x"))), "testing") }
        assertThrows<IllegalArgumentException> { verifier.verify(signed.copy(files = listOf(file.copy(size = 9))), "testing") }
        assertThrows<IllegalArgumentException> { ClientManifestCatalog("https://backend.example.test", verifier).latest("testing") }
    }
}
