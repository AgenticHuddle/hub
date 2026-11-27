package dev.agentichuddle.hub

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import org.slf4j.LoggerFactory

fun main() {
    val config = HubConfig.fromEnvironment(System.getenv())
    LoggerFactory.getLogger("huddle").info(
        "Huddle hub on ws://{}:{}/huddle ({})",
        config.host,
        config.port,
        if (config.token == null) "no token, loopback only" else "token required",
    )
    embeddedServer(CIO, port = config.port, host = config.host) { huddleModule(Router(config)) }
        .start(wait = true)
}
