package dev.agentichuddle.hub

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours

class HubConfigTest {

    @Test
    fun `an empty environment gives the loopback defaults without a token`() {
        val config = HubConfig.fromEnvironment(emptyMap())

        assertEquals(HubConfig(), config)
        assertEquals("127.0.0.1", config.host)
        assertEquals(7350, config.port)
        assertNull(config.token)
    }

    @Test
    fun `environment variables override the defaults and a blank token counts as none`() {
        val config = HubConfig.fromEnvironment(
            mapOf(
                "HUDDLE_HOST" to "localhost",
                "HUDDLE_PORT" to "9000",
                "HUDDLE_TOKEN" to " ",
                "HUDDLE_QUEUE_LIMIT" to "5",
                "HUDDLE_MAX_HOPS" to "3",
                "HUDDLE_DATA_DIR" to "/var/lib/huddle",
                "HUDDLE_MESSAGE_TTL_HOURS" to "12",
            ),
        )

        val expected = HubConfig(host = "localhost", port = 9000, queueLimit = 5, maxHops = 3, messageTtl = 12.hours)
        assertEquals(expected.copy(dataDir = Path.of("/var/lib/huddle")), config)
        assertEquals(48.hours, HubConfig.fromEnvironment(emptyMap()).messageTtl)
        assertNull(HubConfig.fromEnvironment(mapOf("HUDDLE_DATA_DIR" to " ")).dataDir)
    }

    @Test
    fun `a non-loopback host needs a token`() {
        assertFailsWith<IllegalArgumentException> { HubConfig.fromEnvironment(mapOf("HUDDLE_HOST" to "0.0.0.0")) }

        val config = HubConfig.fromEnvironment(mapOf("HUDDLE_HOST" to "0.0.0.0", "HUDDLE_TOKEN" to "secret"))

        assertEquals("secret", config.token)
    }

    @Test
    fun `limits must be sensible`() {
        assertFailsWith<IllegalArgumentException> { HubConfig(queueLimit = 0) }
        assertFailsWith<IllegalArgumentException> { HubConfig(maxHops = -1) }
        assertFailsWith<IllegalArgumentException> { HubConfig(messageTtl = 0.hours) }
    }
}
