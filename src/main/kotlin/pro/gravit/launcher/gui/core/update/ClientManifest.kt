package pro.gravit.launcher.gui.core.update

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID

data class ClientManifest(
    val releaseId: UUID,
    val formatVersion: Int,
    val version: String,
    val channel: String,
    val protocolVersion: Int,
    val minLauncherVersion: String,
    val files: List<ClientManifestFile>,
    val signature: String,
) {
    internal fun signingPayload(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.write("avrora-client-release-v1\u0000".toByteArray(Charsets.UTF_8))
            output.field(releaseId.toString())
            output.field(version)
            output.field(channel)
            output.writeInt(protocolVersion)
            output.field(minLauncherVersion)
            output.writeInt(files.size)
            files.sortedBy(ClientManifestFile::path).forEach { file ->
                output.field(file.path)
                output.writeLong(file.size)
                output.field(file.sha256)
                output.field(file.url)
            }
        }
        return bytes.toByteArray()
    }

    private fun DataOutputStream.field(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }
}
