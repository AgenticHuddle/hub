package dev.agentichuddle.hub

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import org.slf4j.LoggerFactory
import java.nio.file.Files

fun main() {
    val config = HubConfig.fromEnvironment(System.getenv())
    LoggerFactory.getLogger("huddle").info(
        "Huddle hub on ws://{}:{}/huddle ({}, {})",
        config.host,
        config.port,
        when {
            config.enforceIdentities -> "registered keys required, signed for ${config.signedUrl}"
            config.token == null -> "no token, loopback only"
            else -> "token required"
        },
        config.dataDir?.let { "waiting messages in $it" } ?: "waiting messages in memory only",
    )
    // Read once: restart the hub after editing the file.
    val keys = config.keysFile?.let { KeyRegistry.parse(Files.readString(it)) }
    val router = Router(
        config,
        store = config.dataDir?.let(::FileMessageStore) ?: MemoryOnlyStore,
        keys = keys,
        spool = FileSpool(config.dataDir?.resolve("files") ?: Files.createTempDirectory("huddle-files")),
    )
    embeddedServer(CIO, port = config.port, host = config.host) { huddleModule(router) }
        .start(wait = true)
}
