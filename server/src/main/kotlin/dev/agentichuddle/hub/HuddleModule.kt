package dev.agentichuddle.hub

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import kotlin.time.Duration.Companion.seconds

private val PING_PERIOD = 15.seconds
private val PING_TIMEOUT = 30.seconds
private const val MAX_FRAME_BYTES = 64L * 1024

/** `GET /health` and the agents' WebSocket endpoint `/huddle`. */
fun Application.huddleModule(router: Router) {
    install(WebSockets) {
        pingPeriodMillis = PING_PERIOD.inWholeMilliseconds
        timeoutMillis = PING_TIMEOUT.inWholeMilliseconds
        maxFrameSize = MAX_FRAME_BYTES
    }
    routing {
        get("/health") { call.respondText("ok") }
        webSocket("/huddle") { HuddleSession(this, router).run() }
    }
}
