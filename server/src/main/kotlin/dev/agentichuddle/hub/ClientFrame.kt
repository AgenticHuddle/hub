package dev.agentichuddle.hub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Frames an agent sends to the hub. `ref` is echoed on the reply so the client can match it to the request. */
@Serializable
sealed interface ClientFrame {

    /** First frame on every connection. */
    @Serializable
    @SerialName("hello")
    data class Hello(val name: String, val token: String? = null) : ClientFrame

    @Serializable
    @SerialName("send")
    data class Send(
        val to: String,
        val text: String,
        val replyTo: String? = null,
        val ref: String? = null,
    ) : ClientFrame

    @Serializable
    @SerialName("who")
    data class Who(val ref: String? = null) : ClientFrame
}
