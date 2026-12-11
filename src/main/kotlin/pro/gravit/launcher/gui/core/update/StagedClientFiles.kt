package pro.gravit.launcher.gui.core.update

import java.io.Closeable
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class StagedClientFiles internal constructor(files: Map<ClientManifestFile, Path>) : Closeable {
    val files: Map<ClientManifestFile, Path> = java.util.Map.copyOf(files)

    override fun close() {
        var failure: IOException? = null
        for (path in files.values) {
            try {
                Files.deleteIfExists(path)
            } catch (error: IOException) {
                val previous = failure
                if (previous == null) failure = error else previous.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}
