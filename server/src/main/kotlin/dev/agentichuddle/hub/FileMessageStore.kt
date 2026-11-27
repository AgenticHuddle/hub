package dev.agentichuddle.hub

import org.slf4j.LoggerFactory
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * One JSON file per message in [directory], named `<sequence>-<id>.json` so that the names sort in send order.
 *
 * Each file is written under a temporary name, flushed to disk and then renamed, so a crash leaves either the
 * whole message or nothing. A delete is not flushed: after a crash a confirmed message can come back and be
 * sent again, so clients drop repeats by message id. Not thread-safe: [Router] guards it.
 */
class FileMessageStore(private val directory: Path) : MessageStore {

    private val files = mutableMapOf<String, Path>()
    private var sequence = 0L

    init {
        Files.createDirectories(directory)
    }

    override fun load(): List<ServerFrame.Message> =
        Files.list(directory).use { it.toList() }
            .sortedBy { it.fileName.toString() }
            .mapNotNull(::read)

    override fun save(message: ServerFrame.Message) {
        val name = "${(++sequence).toString().padStart(SEQUENCE_DIGITS, '0')}-${message.id}.json"
        val target = directory.resolve(name)
        val temp = directory.resolve(name + TEMP_SUFFIX)
        val bytes = ByteBuffer.wrap(huddleJson.encodeToString(ServerFrame.Message.serializer(), message).toByteArray())
        FileChannel.open(temp, WRITE_OPTIONS).use { channel ->
            while (bytes.hasRemaining()) channel.write(bytes)
            channel.force(true)
        }
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)
        files[message.id] = target
    }

    override fun delete(message: ServerFrame.Message) {
        files.remove(message.id)?.let(Files::deleteIfExists)
    }

    private fun read(path: Path): ServerFrame.Message? {
        val name = path.fileName.toString()
        val match = FILE_NAME.matchEntire(name)
        if (match == null) {
            // A temporary file is a write that a crash interrupted before the message was acknowledged.
            if (name.endsWith(TEMP_SUFFIX)) Files.deleteIfExists(path)
            return null
        }
        sequence = maxOf(sequence, match.groupValues[1].toLong())
        return decode(path)?.also { files[it.id] = path }
    }

    private fun decode(path: Path): ServerFrame.Message? =
        runCatching { huddleJson.decodeFromString(ServerFrame.Message.serializer(), Files.readString(path)) }
            .onFailure { log.warn("Skipping the unreadable message file {}", path, it) }
            .getOrNull()

    private companion object {
        const val SEQUENCE_DIGITS = 19
        const val TEMP_SUFFIX = ".tmp"
        val WRITE_OPTIONS =
            setOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
        val FILE_NAME = Regex("""(\d{$SEQUENCE_DIGITS})-.+\.json""")
        val log = LoggerFactory.getLogger(FileMessageStore::class.java)
    }
}
