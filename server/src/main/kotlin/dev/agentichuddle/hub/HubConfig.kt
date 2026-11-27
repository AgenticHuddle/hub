package dev.agentichuddle.hub

/**
 * Hub settings, read from `HUDDLE_*` environment variables.
 *
 * Without a token the hub only listens on a loopback address: anyone who can reach it can send
 * prompts to every connected agent.
 */
data class HubConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val token: String? = null,
    val queueLimit: Int = DEFAULT_QUEUE_LIMIT,
    val maxHops: Int = DEFAULT_MAX_HOPS,
    val maxTextLength: Int = DEFAULT_MAX_TEXT_LENGTH,
) {

    init {
        require(token != null || host in LOOPBACK_HOSTS) {
            "HUDDLE_HOST=$host is not a loopback address. Set HUDDLE_TOKEN before exposing the hub."
        }
        require(queueLimit > 0) { "HUDDLE_QUEUE_LIMIT must be positive." }
        require(maxHops >= 0) { "HUDDLE_MAX_HOPS must not be negative." }
    }

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 7350
        const val DEFAULT_QUEUE_LIMIT = 100
        const val DEFAULT_MAX_HOPS = 8
        const val DEFAULT_MAX_TEXT_LENGTH = 16_000

        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

        fun fromEnvironment(env: Map<String, String>): HubConfig = HubConfig(
            host = env["HUDDLE_HOST"]?.takeIf { it.isNotBlank() } ?: DEFAULT_HOST,
            port = env["HUDDLE_PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
            token = env["HUDDLE_TOKEN"]?.takeIf { it.isNotBlank() },
            queueLimit = env["HUDDLE_QUEUE_LIMIT"]?.toIntOrNull() ?: DEFAULT_QUEUE_LIMIT,
            maxHops = env["HUDDLE_MAX_HOPS"]?.toIntOrNull() ?: DEFAULT_MAX_HOPS,
        )
    }
}
