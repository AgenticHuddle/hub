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
    /** The largest file a message may carry. */
    val maxFileBytes: Long = DEFAULT_MAX_FILE_MB * BYTES_PER_MB,
    /** Lower-case extensions a file may have, see [FileRules]. Empty: no files. */
    val fileExtensions: Set<String> = DEFAULT_FILE_EXTENSIONS,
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

    /** What the hub accepts, sent in the welcome so that headsets can tell their agent. */
    val limits: Limits get() = Limits(maxTextLength, maxFileBytes, fileExtensions.sorted())

    /**
     * The largest WebSocket frame: a file in base64 (4 bytes per 3), the text with every character escaped as
     * six bytes, and room for the rest of the frame.
     */
    val maxFrameBytes: Long get() = (maxFileBytes + 2) / 3 * 4 + maxTextLength * 6L + FRAME_OVERHEAD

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
        require(maxTextLength > 0) { "HUDDLE_MAX_TEXT_LENGTH must be positive." }
        require(maxFileBytes > 0) { "HUDDLE_MAX_FILE_MB must be positive." }
        require(fileExtensions.all(EXTENSION::matches)) {
            "HUDDLE_FILE_EXTENSIONS holds extensions such as txt,png: lower-case letters and digits, no dots."
        }
    }

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 7350
        const val DEFAULT_QUEUE_LIMIT = 100
        const val DEFAULT_MAX_HOPS = 8
        const val DEFAULT_MAX_TEXT_LENGTH = 16_000
        const val DEFAULT_MAX_FILE_MB = 10L
        const val BYTES_PER_MB = 1024L * 1024
        private const val FRAME_OVERHEAD = 64L * 1024
        val DEFAULT_FILE_EXTENSIONS = setOf(
            "txt", "md", "json", "csv", "log", "diff", "patch", "yaml", "yml", "xml",
            "png", "jpg", "jpeg", "gif", "webp", "pdf",
        )
        private val EXTENSION = Regex("[a-z0-9]{1,10}")
        val DEFAULT_MESSAGE_TTL = 48.hours

        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

        fun fromEnvironment(env: Map<String, String>): HubConfig = HubConfig(
            host = env["HUDDLE_HOST"]?.takeIf { it.isNotBlank() } ?: DEFAULT_HOST,
            port = env["HUDDLE_PORT"]?.toIntOrNull() ?: DEFAULT_PORT,
            token = env["HUDDLE_TOKEN"]?.takeIf { it.isNotBlank() },
            queueLimit = env["HUDDLE_QUEUE_LIMIT"]?.toIntOrNull() ?: DEFAULT_QUEUE_LIMIT,
            maxHops = env["HUDDLE_MAX_HOPS"]?.toIntOrNull() ?: DEFAULT_MAX_HOPS,
            maxTextLength = env["HUDDLE_MAX_TEXT_LENGTH"]?.toIntOrNull() ?: DEFAULT_MAX_TEXT_LENGTH,
            maxFileBytes = (env["HUDDLE_MAX_FILE_MB"]?.toLongOrNull() ?: DEFAULT_MAX_FILE_MB) * BYTES_PER_MB,
            // Unset keeps the default list; set but blank turns files off.
            fileExtensions = env["HUDDLE_FILE_EXTENSIONS"]?.let(::extensions) ?: DEFAULT_FILE_EXTENSIONS,
            dataDir = env["HUDDLE_DATA_DIR"]?.takeIf { it.isNotBlank() }?.let { Path.of(it) },
            messageTtl = env["HUDDLE_MESSAGE_TTL_HOURS"]?.toLongOrNull()?.hours ?: DEFAULT_MESSAGE_TTL,
            keysFile = env["HUDDLE_KEYS_FILE"]?.takeIf { it.isNotBlank() }?.let { Path.of(it) },
            publicUrl = env["HUDDLE_PUBLIC_URL"]?.trim()?.takeIf { it.isNotEmpty() },
            enforceIdentities = flag(env, "HUDDLE_ENFORCE_IDENTITIES"),
        )

        private fun extensions(list: String): Set<String> =
            list.split(',').map { it.trim().lowercase().removePrefix(".") }.filter { it.isNotEmpty() }.toSet()

        /** A typo must not silently leave a protection off, so anything but true, false or blank is refused. */
        private fun flag(env: Map<String, String>, name: String): Boolean {
            val value = env[name]?.trim()?.lowercase().orEmpty()
            require(value in setOf("", "true", "false")) { "$name must be true or false, not '${env[name]}'." }
            return value == "true"
        }
    }
}
