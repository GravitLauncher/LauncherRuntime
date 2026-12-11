package pro.gravit.launcher.gui.core.update

import pro.gravit.launcher.base.profiles.ClientProfile
import pro.gravit.launcher.core.api.features.ProfileFeatureAPI
import pro.gravit.launcher.gui.core.service.avroraGameProtocol
import pro.gravit.launcher.runtime.client.DirBridge
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

object AvroraClientRelease {
    @JvmStatic
    fun verifyProfile(profile: ProfileFeatureAPI.ClientProfile, accessToken: String?): CompletableFuture<VerifiedRelease?> {
        val channel = profile.getProperty("avrora.client.channel") ?: return CompletableFuture.completedFuture(null)
        return try {
            val origin = requireNotNull(System.getenv("AVRORA_BACKEND_URL")) { "Missing Avrora backend URL" }
            val key = requireNotNull(System.getenv("AVRORA_CLIENT_PUBLIC_KEY")) { "Missing client release verification key" }
            val version = requireNotNull(profile.getProperty("avrora.client.version")) { "Missing Avrora client version" }

            val protocol = profile.avroraGameProtocol()
            val verifier = ClientManifestVerifier(key)
            ClientManifestCatalog(origin, verifier).latest(channel, accessToken).thenApply { listed ->
                val manifest = checkRelease(listed.orElse(null), channel, version, protocol)
                VerifiedRelease(manifest, verifier)
            }
        } catch (failure: Exception) {
            CompletableFuture.failedFuture(failure)
        }
    }

    class VerifiedRelease internal constructor(private val manifest: ClientManifest, private val verifier: ClientManifestVerifier) {
        private val plan = ClientDownloadPlan(verifier)

        fun installForProfile(profile: ProfileFeatureAPI.ClientProfile) {
            val root = profileDirectory(profile, create = true)
            ClientUpdateStaging(verifier).stage(root, manifest, manifest.channel).use { staged ->
                ClientUpdateInstaller(verifier).install(root, manifest, manifest.channel, staged)
            }
        }

        fun verifyInstalled(profile: ProfileFeatureAPI.ClientProfile) = verifyRoot(profileDirectory(profile, create = false))

        private fun profileDirectory(profile: ProfileFeatureAPI.ClientProfile, create: Boolean): Path {
            require(profile is ClientProfile) { "Unsupported Avrora client profile" }
            val updates = DirBridge.dirUpdates.toAbsolutePath().normalize()
            val target = updates.resolve(profile.dir).normalize()
            require(target != updates && target.startsWith(updates)) {
                "Client profile directory is outside the updates directory"
            }

            if (create) Files.createDirectories(updates)
            var directory = updates.toRealPath()
            for (part in updates.relativize(target)) {
                directory = directory.resolve(part)
                if (create && Files.notExists(directory, NOFOLLOW_LINKS)) Files.createDirectory(directory)
                require(Files.isDirectory(directory, NOFOLLOW_LINKS) && directory.toRealPath() == directory) {
                    "Invalid client profile directory"
                }
            }
            return directory
        }

        internal fun verifyRoot(root: Path) {
            check(plan.requiredFiles(root, manifest, manifest.channel).isEmpty()) {
                "Downloaded files do not match Avrora release ${manifest.version}"
            }
        }
    }

    internal fun checkRelease(manifest: ClientManifest?, channel: String, version: String, protocol: Int): ClientManifest {
        checkNotNull(manifest) { "No client release published for $channel" }
        check(manifest.version == version && manifest.protocolVersion == protocol) {
            "Published Avrora client release does not match the game profile"
        }
        return manifest
    }
}