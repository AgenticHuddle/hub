package dev.agentichuddle.hub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Frames an agent sends to the hub. `ref` is echoed on the reply so the client can match it to the request. */
@Serializable
sealed interface ClientFrame {

    /**
     * First frame on every connection. With [acks] the client confirms each message it receives with an
     * [Ack], and the hub keeps every message until then. Without it, a message counts as received once sent.
     */
    @Serializable
    @SerialName("hello")
    data class Hello(
        val name: String,
        val token: String? = null,
        val acks: Boolean = false,
        /** Public key and signature that answer the [ServerFrame.Challenge]. */
        val key: String? = null,
        val sig: String? = null,
    ) : ClientFrame

    @Serializable
    @SerialName("send")
    data class Send(
        val to: String,
        val text: String,
        val replyTo: String? = null,
        val ref: String? = null,
        val file: FileUpload? = null,
    ) : ClientFrame

    @Serializable
    @SerialName("who")
    data class Who(val ref: String? = null) : ClientFrame

    /** Confirms that the client has message [id]. The hub does not answer it. */
    @Serializable
    @SerialName("ack")
    data class Ack(val id: String) : ClientFrame

    /** Asks for the file of message [id], which the client received. Answered by [ServerFrame.FileContent]. */
    @Serializable
    @SerialName("fetch")
    data class Fetch(val id: String, val ref: String? = null) : ClientFrame
}
