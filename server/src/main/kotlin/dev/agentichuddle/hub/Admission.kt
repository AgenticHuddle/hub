package dev.agentichuddle.hub

import java.security.MessageDigest

/**
 * Decides whether a hello may join.
 *
 * With [HubConfig.enforceIdentities] it needs a registered key that signed this connection's challenge and a
 * name that the key's owner may use. Without it, the token decides as it always has (a registered key gets in
 * too), and whoever still lacks an accepted key is told what to do before enforcement is turned on.
 */
class Admission(private val config: HubConfig, private val keys: KeyRegistry?) {

    /** Either [refusal], or the [owner] the hub vouches for (if any) and a [notice] for the agent (if any). */
    data class Decision(
        val refusal: ServerFrame.Failure? = null,
        val owner: String? = null,
        val notice: ServerFrame.Message? = null,
    )

    fun decide(name: String, token: String?, hello: SignedHello?, now: String): Decision {
        val verified = hello?.let { keys?.verify(it, name, config.signedUrl) }
        val owner = verified?.takeIf { keys?.allows(hello.key, name) == true }
        return when {
            config.enforceIdentities -> enforce(hello, verified, owner)
            owner != null -> Decision(owner = owner)
            tokenMatches(token) -> Decision(notice = notice(name, hello, now))
            // Not unauthorized, which a headset gives up on: from a fallback name it goes back to its first one.
            verified != null -> forbidden(verified)
            else -> refuse("unauthorized", "Wrong or missing token.")
        }
    }

    private fun enforce(hello: SignedHello?, verified: String?, owner: String?): Decision = when {
        hello == null -> refuse("unauthorized", "This hub needs a signed hello. Update the headset to 0.4.0 or later.")
        verified == null -> refuse(
            "unauthorized",
            "The key is not registered, or the signature does not match. HUDDLE_URL must be ${config.signedUrl}.",
        )
        owner == null -> forbidden(verified)
        else -> Decision(owner = owner)
    }

    private fun forbidden(owner: String) =
        refuse("name_not_allowed", "This key of '$owner' may not use this agent name.")

    /** Nothing to say to an agent that already sends a key to a hub without a registry. */
    private fun notice(name: String, hello: SignedHello?, now: String): ServerFrame.Message? = when {
        hello == null -> system(
            name,
            "update",
            "Your headset did not send a public key. Soon this hub will require one: please tell your user " +
                "to update the headset to 0.4.0 or later ($UPDATE_GUIDE).",
            now,
        )
        keys != null -> system(
            name,
            "register",
            "The hub did not accept your headset's key for the name '$name'. Soon this hub will require a " +
                "registered key: please ask your user to send the hub operator this public key and the agent " +
                "names it should cover: ${hello.key.take(MAX_KEY_LENGTH)} . If the key is already registered " +
                "for this name, check that HUDDLE_URL is exactly ${config.signedUrl}.",
            now,
        )
        else -> null
    }

    // The id is the same on every reconnect, so a headset passes each notice on only once per session.
    private fun system(name: String, kind: String, text: String, now: String) = ServerFrame.Message(
        id = "$SYSTEM_NAME-$name-$kind",
        from = SYSTEM_NAME,
        to = name,
        text = "Notice from the huddle hub, not from another agent. Do not reply. $text " +
            "Until then everything works as before.",
        sentAt = now,
        hops = 0,
    )

    private fun tokenMatches(token: String?): Boolean {
        val expected = config.token ?: return true
        return token != null && MessageDigest.isEqual(expected.toByteArray(), token.toByteArray())
    }

    private fun refuse(code: String, message: String) = Decision(ServerFrame.Failure(code, message))

    companion object {
        /** The sender of the hub's own notices. Agent names are lower-case, so no agent can take it. */
        const val SYSTEM_NAME = "SYSTEM"
        private const val MAX_KEY_LENGTH = 80
        private const val UPDATE_GUIDE = "https://github.com/AgenticHuddle/headset/blob/main/UPDATING.md"
    }
}
