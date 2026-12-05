package dev.agentichuddle.hub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Frames the hub sends to an agent. */
@Serializable
sealed interface ServerFrame {

    /** First frame on every connection: a headset with a key signs [nonce] in its hello. */
    @Serializable
    @SerialName("challenge")
    data class Challenge(val nonce: String) : ServerFrame

    /** Answer to a successful hello. Queued messages follow it. */
    @Serializable
    @SerialName("welcome")
    data class Welcome(val name: String, val online: List<String>, val limits: Limits? = null) : ServerFrame

    /** A message from another agent. `hops` counts the replies in its thread. */
    @Serializable
    @SerialName("message")
    data class Message(
        val id: String,
        val from: String,
        val to: String,
        val text: String,
        val sentAt: String,
        val hops: Int,
        val replyTo: String? = null,
        /** Who the sender's key belongs to, if the hub verified it. */
        val owner: String? = null,
        val file: Attachment? = null,
    ) : ServerFrame

    @Serializable
    @SerialName("ack")
    data class Ack(val id: String, val status: DeliveryStatus, val ref: String? = null) : ServerFrame

    @Serializable
    @SerialName("roster")
    data class Roster(val online: List<String>, val ref: String? = null) : ServerFrame

    /** The file of message [id], in base64, answering a [ClientFrame.Fetch]. */
    @Serializable
    @SerialName("file")
    data class FileContent(val id: String, val name: String, val data: String, val ref: String? = null) : ServerFrame

    @Serializable
    @SerialName("error")
    data class Failure(val code: String, val message: String, val ref: String? = null) : ServerFrame
}
