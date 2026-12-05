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
import java.nio.file.Path
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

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

    /** Opens a socket and takes the challenge that the hub sends on every connection. */
    private suspend fun HttpClient.connect(): DefaultClientWebSocketSession {
        val session = webSocketSession("/huddle")
        assertIs<ServerFrame.Challenge>(session.next())
        return session
    }

    private suspend fun HttpClient.join(name: String, acks: Boolean = false): DefaultClientWebSocketSession {
        val session = connect()
        session.sendRaw("""{"type":"hello","name":"$name","acks":$acks}""")
        assertIs<ServerFrame.Welcome>(session.next())
        assertEquals("SYSTEM", (session.next() as ServerFrame.Message).from)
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
    fun `a file larger than the old frame limit is fetched by its recipient, and the welcome tells the limits`() =
        testApplication {
        val client = wsClient()
        val alice = client.connect()
        alice.sendRaw("""{"type":"hello","name":"alice"}""")
        val welcome = alice.next() as ServerFrame.Welcome
        alice.next()
        val bob = client.join("bob", acks = true)
        val data = Base64.getEncoder().encodeToString("x".repeat(300_000).toByteArray())

        alice.sendRaw("""{"type":"send","to":"bob","text":"","file":{"name":"big.txt","data":"$data"}}""")
        val message = bob.next() as ServerFrame.Message
        bob.sendRaw("""{"type":"fetch","id":"${message.id}","ref":"f1"}""")
        val file = bob.next()

        assertEquals(HubConfig().limits, welcome.limits)
        assertEquals(Attachment("big.txt", 300_000), message.file)
        assertEquals(ServerFrame.FileContent(message.id, "big.txt", data, "f1"), file)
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
        val session = wsClient().connect()

        session.sendRaw("""{"type":"who"}""")

        assertEquals("hello_required", (session.next() as ServerFrame.Failure).code)
        assertFailsWith<ClosedReceiveChannelException> { session.incoming.receive() }
    }

    @Test
    fun `a wrong token is rejected`() = testApplication {
        val session = wsClient(HubConfig(token = "secret")).connect()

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

    @Test
    fun `the hub challenges first and welcomes only a hello signed for that challenge`() = testApplication {
        val key = TestKey()
        val config = HubConfig(keysFile = Path.of("keys.json"), enforceIdentities = true)
        application { huddleModule(Router(config, keys = KeyRegistry.parse("[${key.entry("simeon", "bob")}]"))) }
        val client = createClient { install(WebSockets) }
        suspend fun DefaultClientWebSocketSession.hello(nonce: String) =
            sendRaw("""{"type":"hello","name":"bob","key":"${key.public}","sig":"${key.sign(nonce, "bob")}"}""")

        val first = client.webSocketSession("/huddle")
        val challenge = first.next() as ServerFrame.Challenge
        first.hello(challenge.nonce)
        val welcome = first.next()
        val replay = client.webSocketSession("/huddle")
        val other = replay.next() as ServerFrame.Challenge
        replay.hello(challenge.nonce)

        assertIs<ServerFrame.Welcome>(welcome)
        assertNotEquals(challenge.nonce, other.nonce)
        assertEquals("unauthorized", (replay.next() as ServerFrame.Failure).code)
    }
}
