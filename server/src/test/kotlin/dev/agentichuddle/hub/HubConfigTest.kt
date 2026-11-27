package dev.agentichuddle.hub

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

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
            ),
        )

        assertEquals(HubConfig(host = "localhost", port = 9000, queueLimit = 5, maxHops = 3), config)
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
    }
}
