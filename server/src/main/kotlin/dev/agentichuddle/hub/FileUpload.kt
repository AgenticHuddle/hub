package dev.agentichuddle.hub

import kotlinx.serialization.Serializable

/** A file on a [ClientFrame.Send]: its name, checked by [FileRules], and its content in base64. */
@Serializable
data class FileUpload(val name: String, val data: String)
