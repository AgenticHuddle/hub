package dev.agentichuddle.hub

import kotlinx.serialization.Serializable

/** What the hub accepts, see [HubConfig]. */
@Serializable
data class Limits(val maxTextLength: Int, val maxFileBytes: Long, val fileExtensions: List<String>)
