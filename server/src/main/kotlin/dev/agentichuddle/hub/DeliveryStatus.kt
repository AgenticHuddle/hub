package dev.agentichuddle.hub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class DeliveryStatus {
    /** The recipient is online and the message is on its way. */
    @SerialName("delivered")
    DELIVERED,

    /** The recipient is offline; the hub hands the message over if it joins within the message TTL. */
    @SerialName("queued")
    QUEUED,
}
