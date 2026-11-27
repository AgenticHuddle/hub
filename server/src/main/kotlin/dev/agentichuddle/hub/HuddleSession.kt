package dev.agentichuddle.hub

import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.seconds

/** One agent's WebSocket connection: hello first, then requests until the socket closes. */
class HuddleSession(private val socket: WebSocketSession, private val router: Router) {

    suspend fun run() {
        val hello = withTimeoutOrNull(HELLO_TIMEOUT) { nextFrame() }
        if (hello !is ClientFrame.Hello) {
            reject(ServerFrame.Failure("hello_required", """Send {"type":"hello","name":"<your name>"} first."""))
            return
        }
        // Unlimited: a stalled socket is closed by the WebSocket ping timeout, which ends this session.
        val outbox = Channel<ServerFrame>(Channel.UNLIMITED)
        router.join(hello.name, hello.token, outbox, hello.acks)?.let {
            reject(it)
            return
        }
        log.info("{} joined", hello.name)
        coroutineScope {
            launch {
                runCatching { for (frame in outbox) socket.send(Frame.Text(encodeServerFrame(frame))) }
            }
            try {
                serve(hello.name, outbox)
            } finally {
                withContext(NonCancellable) { router.leave(hello.name, outbox) }
                outbox.close()
                log.info("{} left", hello.name)
            }
        }
    }

    private suspend fun serve(name: String, outbox: SendChannel<ServerFrame>) {
        for (frame in socket.incoming) {
            if (frame !is Frame.Text) continue
            val reply = when (val request = decodeClientFrame(frame.readText())) {
                null -> ServerFrame.Failure("bad_frame", "That frame is not a valid hello, send, who or ack frame.")
                is ClientFrame.Hello -> ServerFrame.Failure("already_joined", "This connection joined as '$name'.")
                is ClientFrame.Send -> router.send(name, request)
                is ClientFrame.Who -> router.roster(request.ref)
                is ClientFrame.Ack -> {
                    router.ack(name, request.id)
                    null
                }
            }
            reply?.let { outbox.trySend(it) }
        }
    }

    private suspend fun nextFrame(): ClientFrame? {
        for (frame in socket.incoming) {
            if (frame is Frame.Text) return decodeClientFrame(frame.readText())
        }
        return null
    }

    private suspend fun reject(failure: ServerFrame.Failure) {
        log.info("Rejected a connection: {}", failure.code)
        runCatching {
            socket.send(Frame.Text(encodeServerFrame(failure)))
            socket.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, failure.code))
        }
    }

    private companion object {
        val HELLO_TIMEOUT = 10.seconds
        val log = LoggerFactory.getLogger(HuddleSession::class.java)
    }
}
