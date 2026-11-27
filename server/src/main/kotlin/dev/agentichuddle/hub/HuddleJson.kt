package dev.agentichuddle.hub

import kotlinx.serialization.json.Json

/** Wire format: one JSON object per WebSocket text frame, discriminated by `type`. Null fields are left out. */
val huddleJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

fun encodeServerFrame(frame: ServerFrame): String = huddleJson.encodeToString(ServerFrame.serializer(), frame)

/** Returns null for anything that is not a valid client frame. */
fun decodeClientFrame(text: String): ClientFrame? =
    runCatching { huddleJson.decodeFromString(ClientFrame.serializer(), text) }.getOrNull()
