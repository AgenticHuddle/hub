package dev.agentichuddle.hub

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class HuddleModuleTest {

    private fun ApplicationTestBuilder.wsClient(config: HubConfig = HubConfig()): HttpClient {
        application { huddleModule(Router(config)) }
        return createClient { install(WebSockets) }
    }

    private suspend fun DefaultClientWebSocketSession.sendRaw(json: String) = send(Frame.Text(json))

    private suspend fun DefaultClientWebSocketSession.next(): ServerFrame {
        val frame = incoming.receive()
        return huddleJson.decodeFromString(ServerFrame.serializer(), (frame as Frame.Text).readText())
    }

    private suspend fun HttpClient.join(name: String, acks: Boolean = false): DefaultClientWebSocketSession {
        val session = webSocketSession("/huddle")
        session.sendRaw("""{"type":"hello","name":"$name","acks":$acks}""")
        assertIs<ServerFrame.Welcome>(session.next())
        return session
    }

    @Test
    fun `health answers ok`() = testApplication {
        val client = wsClient()

        assertEquals("ok", client.get("/health").bodyAsText())
    }

    @Test
    fun `two agents exchange a message and a reply`() = testApplication {
        val client = wsClient()
        val alice = client.join("alice")
        val bob = client.join("bob")

        alice.sendRaw("""{"type":"send","to":"bob","text":"ping","ref":"r1"}""")
        val ack = alice.next()
        val message = bob.next()
        bob.sendRaw("""{"type":"send","to":"alice","text":"pong","replyTo":"${(message as ServerFrame.Message).id}"}""")
        bob.next()
        val reply = alice.next()

        assertEquals(DeliveryStatus.DELIVERED, (ack as ServerFrame.Ack).status)
        assertEquals("r1", ack.ref)
        assertEquals("ping", message.text)
        assertEquals("alice", message.from)
        assertEquals(1, (reply as ServerFrame.Message).hops)
    }

    @Test
    fun `a message comes again after a reconnect until the agent acks it`() = testApplication {
        val client = wsClient()
        val alice = client.join("alice")
        val first = client.join("bob", acks = true)
        alice.sendRaw("""{"type":"send","to":"bob","text":"ping"}""")
        alice.next()
        val sent = first.next() as ServerFrame.Message
        first.close()
        awaitOffline(alice, "bob")

        val second = client.join("bob", acks = true)
        val again = second.next() as ServerFrame.Message
        second.sendRaw("""{"type":"ack","id":"${again.id}"}""")
        second.close()
        awaitOffline(alice, "bob")
        val third = client.join("bob", acks = true)
        third.sendRaw("""{"type":"who","ref":"w"}""")

        assertEquals(sent, again)
        assertIs<ServerFrame.Roster>(third.next())
    }

    /** Asks the hub through [observer] until [name] has left the roster. */
    private suspend fun awaitOffline(observer: DefaultClientWebSocketSession, name: String) {
        do {
            observer.sendRaw("""{"type":"who"}""")
            val online = (observer.next() as ServerFrame.Roster).online
        } while (name in online)
    }

    @Test
    fun `who lists the online agents`() = testApplication {
        val client = wsClient()
        val alice = client.join("alice")
        client.join("bob")

        alice.sendRaw("""{"type":"who","ref":"w"}""")

        assertEquals(ServerFrame.Roster(listOf("alice", "bob"), "w"), alice.next())
    }

    @Test
    fun `a connection that does not start with hello is rejected and closed`() = testApplication {
        val session = wsClient().webSocketSession("/huddle")

        session.sendRaw("""{"type":"who"}""")

        assertEquals("hello_required", (session.next() as ServerFrame.Failure).code)
        assertFailsWith<ClosedReceiveChannelException> { session.incoming.receive() }
    }

    @Test
    fun `a wrong token is rejected`() = testApplication {
        val session = wsClient(HubConfig(token = "secret")).webSocketSession("/huddle")

        session.sendRaw("""{"type":"hello","name":"alice","token":"nope"}""")

        assertEquals("unauthorized", (session.next() as ServerFrame.Failure).code)
    }

    @Test
    fun `garbage and a second hello get errors without dropping the connection`() = testApplication {
        val alice = wsClient().join("alice")

        alice.sendRaw("not json")
        val garbage = alice.next()
        alice.sendRaw("""{"type":"hello","name":"alice"}""")
        val secondHello = alice.next()
        alice.sendRaw("""{"type":"who"}""")

        assertEquals("bad_frame", (garbage as ServerFrame.Failure).code)
        assertEquals("already_joined", (secondHello as ServerFrame.Failure).code)
        assertIs<ServerFrame.Roster>(alice.next())
    }

    @Test
    fun `a name is free again once its agent disconnects`() = testApplication {
        val client = wsClient()
        val first = client.join("alice")
        first.close()
        first.incoming.receiveCatching()

        val observer = client.join("observer")
        var online: List<String>
        do {
            observer.sendRaw("""{"type":"who"}""")
            online = (observer.next() as ServerFrame.Roster).online
        } while ("alice" in online)

        client.join("alice")
    }
}
