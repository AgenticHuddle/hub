package dev.agentichuddle.hub

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries

/**
 * The files that messages carried, as `<directory>/<recipient>/<message id>/<file name>`, kept for their
 * recipient to fetch, as often as it likes, until they expire. Recipient names and message ids are checked
 * before they get here, and file names by [FileRules], so all three are safe path parts.
 */
class FileSpool(private val directory: Path) {

    init {
        Files.createDirectories(directory)
    }

    // ponytail: not flushed like FileMessageStore, so a crash right after a send can leave a cut-off file; write
    // through a temporary file and force it if that ever matters.
    fun save(to: String, id: String, name: String, bytes: ByteArray) {
        val folder = Files.createDirectories(directory.resolve(to).resolve(id))
        Files.write(folder.resolve(name), bytes)
    }

    /** The name and content of the file of message [id] for [to], or null if there is none. */
    fun read(to: String, id: String): Pair<String, ByteArray>? = try {
        val folder = directory.resolve(to).resolve(id)
        val file = if (folder.isDirectory()) folder.listDirectoryEntries().firstOrNull() else null
        file?.let { it.fileName.toString() to Files.readAllBytes(it) }
    } catch (_: IOException) {
        // Deleted by an expiry in the meantime.
        null
    }

    fun delete(to: String, id: String) {
        val folder = directory.resolve(to).resolve(id)
        if (folder.isDirectory()) folder.listDirectoryEntries().forEach(Files::deleteIfExists)
        Files.deleteIfExists(folder)
    }

    /** Deletes every file saved before [cutoff]. */
    fun expire(cutoff: Instant) {
        directory.listDirectoryEntries().filter { it.isDirectory() }.forEach { recipient ->
            recipient.listDirectoryEntries()
                .filter { Files.getLastModifiedTime(it).toInstant() < cutoff }
                .forEach { delete(recipient.fileName.toString(), it.fileName.toString()) }
        }
    }
}
