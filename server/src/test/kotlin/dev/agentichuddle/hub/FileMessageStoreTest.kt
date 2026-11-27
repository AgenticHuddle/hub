package dev.agentichuddle.hub

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileMessageStoreTest {

    @TempDir
    lateinit var dir: Path

    private fun message(id: String, to: String = "bob") =
        ServerFrame.Message(id, "alice", to, "text $id", "2026-11-27T10:00:00Z", hops = 1, replyTo = "earlier")

    @Test
    fun `saved messages come back in send order after a restart`() {
        val first = FileMessageStore(dir)
        listOf("z", "a", "m").forEach { first.save(message(it)) }

        assertEquals(listOf(message("z"), message("a"), message("m")), FileMessageStore(dir).load())
    }

    @Test
    fun `a deleted message is gone after a restart`() {
        val store = FileMessageStore(dir)
        store.save(message("keep"))
        store.save(message("drop"))

        store.delete(message("drop"))
        store.delete(message("unknown"))

        assertEquals(listOf(message("keep")), FileMessageStore(dir).load())
    }

    @Test
    fun `messages saved after a restart sort after the ones loaded`() {
        FileMessageStore(dir).save(message("old"))
        val reloaded = FileMessageStore(dir)
        reloaded.load()

        reloaded.save(message("new"))
        reloaded.delete(message("old"))

        assertEquals(listOf(message("new")), FileMessageStore(dir).load())
    }

    @Test
    fun `loading removes interrupted writes and skips unreadable and foreign files`() {
        FileMessageStore(dir).save(message("good"))
        Files.writeString(dir.resolve("0000000000000000009-half.json.tmp"), "{")
        Files.writeString(dir.resolve("0000000000000000010-broken.json"), "not json")
        Files.writeString(dir.resolve("notes.txt"), "hello")

        val loaded = FileMessageStore(dir).load()

        assertEquals(listOf(message("good")), loaded)
        val names = dir.listDirectoryEntries().map { it.name }
        assertFalse(names.any { it.endsWith(".tmp") })
        assertTrue("notes.txt" in names && "0000000000000000010-broken.json" in names)
    }
}
