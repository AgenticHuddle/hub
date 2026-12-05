package dev.agentichuddle.hub

import kotlinx.serialization.Serializable

/**
 * The file on a [ServerFrame.Message]: only its name and size. The recipient fetches the content with a
 * [ClientFrame.Fetch] when it wants it.
 */
@Serializable
data class Attachment(val name: String, val size: Long)
