package dev.agentichuddle.hub

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
    fun `message and file limits come from the environment, and a blank extension list turns files off`() {
        val config = HubConfig.fromEnvironment(
            mapOf(
                "HUDDLE_MAX_TEXT_LENGTH" to "100",
                "HUDDLE_MAX_FILE_MB" to "2",
                "HUDDLE_FILE_EXTENSIONS" to " .TXT, png ,",
            ),
        )

        assertEquals(Limits(100, 2L * 1024 * 1024, listOf("png", "txt")), config.limits)
        assertTrue(config.maxFrameBytes > 2L * 1024 * 1024 * 4 / 3)
        assertEquals(emptySet(), HubConfig.fromEnvironment(mapOf("HUDDLE_FILE_EXTENSIONS" to " ")).fileExtensions)
        assertEquals(HubConfig.DEFAULT_FILE_EXTENSIONS, HubConfig.fromEnvironment(emptyMap()).fileExtensions)
        assertFailsWith<IllegalArgumentException> {
            HubConfig.fromEnvironment(mapOf("HUDDLE_FILE_EXTENSIONS" to "tar.gz"))
        }
        assertFailsWith<IllegalArgumentException> { HubConfig.fromEnvironment(mapOf("HUDDLE_MAX_FILE_MB" to "0")) }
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

    @Test
    fun `enforced identities allow a non-loopback host without a token`() {
        val env = mapOf(
            "HUDDLE_HOST" to "0.0.0.0",
            "HUDDLE_KEYS_FILE" to "keys.json",
            "HUDDLE_ENFORCE_IDENTITIES" to "TRUE",
        )
        assertFailsWith<IllegalArgumentException> { HubConfig.fromEnvironment(env) }

        val config = HubConfig.fromEnvironment(env + ("HUDDLE_PUBLIC_URL" to " wss://huddle.example.com/huddle "))

        assertTrue(config.enforceIdentities)
        assertEquals(Path.of("keys.json"), config.keysFile)
        assertEquals("wss://huddle.example.com/huddle", config.signedUrl)
    }

    @Test
    fun `the signed url defaults to the loopback address and blank settings count as none`() {
        val env = mapOf("HUDDLE_KEYS_FILE" to " ", "HUDDLE_PUBLIC_URL" to " ")

        assertNull(HubConfig.fromEnvironment(env).keysFile)
        assertEquals("ws://127.0.0.1:7350/huddle", HubConfig.fromEnvironment(env).signedUrl)
        assertEquals("ws://[::1]:9000/huddle", HubConfig(host = "::1", port = 9000).signedUrl)
    }

    @Test
    fun `identities are enforced only when asked, and need a keys file`() {
        val keys = mapOf("HUDDLE_KEYS_FILE" to "keys.json")

        assertFalse(HubConfig.fromEnvironment(keys).enforceIdentities)
        listOf("false", " ").forEach {
            assertFalse(HubConfig.fromEnvironment(keys + ("HUDDLE_ENFORCE_IDENTITIES" to it)).enforceIdentities)
        }
        listOf("1", "yes", "\"true\"").forEach {
            assertFailsWith<IllegalArgumentException>(it) {
                HubConfig.fromEnvironment(keys + ("HUDDLE_ENFORCE_IDENTITIES" to it))
            }
        }
        assertFailsWith<IllegalArgumentException> { HubConfig(enforceIdentities = true) }
        // Without enforcement unsigned agents still get in, so an exposed hub still needs the token.
        assertFailsWith<IllegalArgumentException> {
            HubConfig(host = "0.0.0.0", keysFile = Path.of("keys.json"), publicUrl = "wss://h/huddle")
        }
    }
}
