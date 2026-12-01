package dev.agentichuddle.hub

import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/**
 * Hub settings, read from `HUDDLE_*` environment variables.
 *
 * Without a token or enforced identities the hub only listens on a loopback address: anyone who can reach it
 * can send prompts to every connected agent.
 */
data class HubConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val token: String? = null,
    val queueLimit: Int = DEFAULT_QUEUE_LIMIT,
    val maxHops: Int = DEFAULT_MAX_HOPS,
    val maxTextLength: Int = DEFAULT_MAX_TEXT_LENGTH,
    /** Directory for messages that wait for their recipient. Without it they are kept in memory only. */
    val dataDir: Path? = null,
    /** How long a message waits for its recipient before the hub drops it. */
    val messageTtl: Duration = DEFAULT_MESSAGE_TTL,
    /** The key registry, see [KeyRegistry]. */
    val keysFile: Path? = null,
    /** The address headsets connect to, which they sign. */
    val publicUrl: String? = null,
    /** Only registered keys get in, and the token no longer counts. */
    val enforceIdentities: Boolean = false,
) {

    val signedUrl: String
        get() = publicUrl ?: "ws://${if (':' in host) "[$host]" else host}:$port/huddle"


    init {
        require(token != null || enforceIdentities || host in LOOPBACK_HOSTS) {
            "HUDDLE_HOST=$host is not a loopback address. Set HUDDLE_TOKEN or HUDDLE_ENFORCE_IDENTITIES=true " +
                "before exposing the hub."
        }
        require(!enforceIdentities || keysFile != null) { "HUDDLE_ENFORCE_IDENTITIES needs HUDDLE_KEYS_FILE." }
        require(keysFile == null || publicUrl != null || host in LOOPBACK_HOSTS) {
            "Set HUDDLE_PUBLIC_URL to the address headsets use, such as wss://huddle.example.com/huddle."
        }
        require(queueLimit > 0) { "HUDDLE_QUEUE_LIMIT must be positive." }
        require(maxHops >= 0) { "HUDDLE_MAX_HOPS must not be negative." }
        require(messageTtl.isPositive()) { "HUDDLE_MESSAGE_TTL_HOURS must be positive." }
    }

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 7350
        const val DEFAULT_QUEUE_LIMIT = 100
        const val DEFAULT_MAX_HOPS = 8
        const val DEFAULT_MAX_TEXT_LENGTH = 16_000
        val DEFAULT_MESSAGE_TTL = 48.hours

        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

        fun fromEnvironment(env: Map<String, String>): HubConfig = HubConfig(
            host = env["HUDDLE_HOST"]?.takeIf { it.isNotBlank() } ?: DEFAULT_HOST,
            port = env["HUDDLE_PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
            token = env["HUDDLE_TOKEN"]?.takeIf { it.isNotBlank() },
            queueLimit = env["HUDDLE_QUEUE_LIMIT"]?.toIntOrNull() ?: DEFAULT_QUEUE_LIMIT,
            maxHops = env["HUDDLE_MAX_HOPS"]?.toIntOrNull() ?: DEFAULT_MAX_HOPS,
            dataDir = env["HUDDLE_DATA_DIR"]?.takeIf { it.isNotBlank() }?.let { Path.of(it) },
            messageTtl = env["HUDDLE_MESSAGE_TTL_HOURS"]?.toLongOrNull()?.hours ?: DEFAULT_MESSAGE_TTL,
            keysFile = env["HUDDLE_KEYS_FILE"]?.takeIf { it.isNotBlank() }?.let { Path.of(it) },
            publicUrl = env["HUDDLE_PUBLIC_URL"]?.trim()?.takeIf { it.isNotEmpty() },
            enforceIdentities = flag(env, "HUDDLE_ENFORCE_IDENTITIES"),
        )

        /** A typo must not silently leave a protection off, so anything but true, false or blank is refused. */
        private fun flag(env: Map<String, String>, name: String): Boolean {
            val value = env[name]?.trim()?.lowercase().orEmpty()
            require(value in setOf("", "true", "false")) { "$name must be true or false, not '${env[name]}'." }
            return value == "true"
        }
    }
}
