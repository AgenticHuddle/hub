package dev.agentichuddle.hub

/** The public [key] of a hello and its [signature] over the [nonce] the hub sent on that connection. */
data class SignedHello(val key: String, val signature: String, val nonce: String)
