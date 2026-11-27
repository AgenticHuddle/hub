package dev.agentichuddle.hub

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouterTest {

    private var nextId = 0
    private val clock = Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC)

    private fun router(config: HubConfig = HubConfig()) = Router(config, clock) { "m${++nextId}" }

    private fun outbox() = Channel<ServerFrame>(Channel.UNLIMITED)

    private fun Channel<ServerFrame>.drain(): List<ServerFrame> = generateSequence { tryReceive().getOrNull() }.toList()

    private fun failureCode(frame: ServerFrame?): String? = (frame as? ServerFrame.Failure)?.code

    @Test
    fun `a joining agent gets a welcome that lists everyone online`() = runTest {
        val router = router()
        router.join("alice", null, outbox())
        val bob = outbox()

        assertNull(router.join("bob", null, bob))

        assertEquals(listOf<ServerFrame>(ServerFrame.Welcome("bob", listOf("alice", "bob"))), bob.drain())
    }

    @Test
    fun `join rejects a wrong token, a bad name and a name already in use`() = runTest {
        val router = router(HubConfig(token = "secret"))

        assertEquals("unauthorized", failureCode(router.join("alice", "wrong", outbox())))
        assertEquals("unauthorized", failureCode(router.join("alice", null, outbox())))
        assertEquals("bad_name", failureCode(router.join("Alice!", "secret", outbox())))
        assertNull(router.join("alice", "secret", outbox()))
        assertEquals("name_taken", failureCode(router.join("alice", "secret", outbox())))
    }

    @Test
    fun `a message to an online agent is delivered and acknowledged with the request ref`() = runTest {
        val router = router()
        router.join("alice", null, outbox())
        val bob = outbox()
        router.join("bob", null, bob)
        bob.drain()

        val ack = router.send("alice", ClientFrame.Send(to = "bob", text = "hi", ref = "r1"))

        assertEquals(ServerFrame.Ack("m1", DeliveryStatus.DELIVERED, "r1"), ack)
        assertEquals(
            listOf<ServerFrame>(
                ServerFrame.Message("m1", "alice", "bob", "hi", "2026-11-27T10:00:00Z", hops = 0),
            ),
            bob.drain(),
        )
    }

    @Test
    fun `messages to an offline agent are queued and follow the welcome when it joins`() = runTest {
        val router = router()
        router.join("alice", null, outbox())

        val ack = router.send("alice", ClientFrame.Send(to = "bob", text = "first"))
        router.send("alice", ClientFrame.Send(to = "bob", text = "second"))
        val bob = outbox()
        router.join("bob", null, bob)

        assertEquals(DeliveryStatus.QUEUED, (ack as ServerFrame.Ack).status)
        val frames = bob.drain()
        assertIs<ServerFrame.Welcome>(frames.first())
        assertEquals(listOf("first", "second"), frames.drop(1).map { (it as ServerFrame.Message).text })
    }

    @Test
    fun `the offline queue is bounded`() = runTest {
        val router = router(HubConfig(queueLimit = 1))

        router.send("alice", ClientFrame.Send(to = "bob", text = "one"))
        val second = router.send("alice", ClientFrame.Send(to = "bob", text = "two"))

        assertEquals("queue_full", failureCode(second))
    }

    @Test
    fun `replies count hops and the hub stops a thread at the hop limit`() = runTest {
        val router = router(HubConfig(maxHops = 2))
        router.join("alice", null, outbox())
        val bob = outbox()
        router.join("bob", null, bob)
        bob.drain()

        suspend fun reply(from: String, to: String, previous: ServerFrame?): ServerFrame =
            router.send(from, ClientFrame.Send(to = to, text = "...", replyTo = (previous as ServerFrame.Ack).id))

        val first = router.send("alice", ClientFrame.Send(to = "bob", text = "q"))
        val second = reply("bob", "alice", first)
        val third = reply("alice", "bob", second)
        val fourth = reply("bob", "alice", third)

        assertEquals(2, (bob.drain().last() as ServerFrame.Message).hops)
        assertEquals("hop_limit", failureCode(fourth))
    }

    @Test
    fun `a reply to a message the hub no longer remembers counts as one hop`() = runTest {
        val router = router()
        val bob = outbox()
        router.join("bob", null, bob)
        bob.drain()

        router.send("alice", ClientFrame.Send(to = "bob", text = "late", replyTo = "forgotten"))

        assertEquals(1, (bob.drain().single() as ServerFrame.Message).hops)
    }

    @Test
    fun `send rejects self messages, bad names, empty text and oversized text`() = runTest {
        val router = router(HubConfig(maxTextLength = 5))

        assertEquals("self_send", failureCode(router.send("alice", ClientFrame.Send("alice", "hi"))))
        assertEquals("bad_name", failureCode(router.send("alice", ClientFrame.Send("B O B", "hi"))))
        assertEquals("empty", failureCode(router.send("alice", ClientFrame.Send("bob", "  "))))
        assertEquals("too_large", failureCode(router.send("alice", ClientFrame.Send("bob", "toolong"))))
    }

    @Test
    fun `leave only removes the connection that registered the name`() = runTest {
        val router = router()
        val stale = outbox()
        router.join("alice", null, stale)
        router.leave("alice", stale)
        val fresh = outbox()
        router.join("alice", null, fresh)

        router.leave("alice", stale)

        assertEquals(listOf("alice"), router.roster("r9").online)
        assertEquals("r9", router.roster("r9").ref)
        router.leave("alice", fresh)
        assertTrue(router.roster(null).online.isEmpty())
    }
}
