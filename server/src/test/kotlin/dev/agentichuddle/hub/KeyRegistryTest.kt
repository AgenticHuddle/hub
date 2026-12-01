package dev.agentichuddle.hub

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyRegistryTest {

    private val first = TestKey()
    private val second = TestKey()

    private fun registry(vararg entries: String) = KeyRegistry.parse(entries.joinToString(",", "[", "]"))

    @Test
    fun `a valid signature from a registered key names its owner`() {
        val registry = registry(first.entry("simeon", "billing-api*"))

        assertEquals("simeon", registry.verify(first.proof("billing-api"), "billing-api", TestKey.URL))
    }

    @Test
    fun `the signature covers the nonce, the name and the url`() {
        val registry = registry(first.entry("simeon", "*"))
        val proof = first.proof("bob")

        assertNull(registry.verify(proof.copy(nonce = "n2"), "bob", TestKey.URL))
        assertNull(registry.verify(proof, "alice", TestKey.URL))
        assertNull(registry.verify(proof, "bob", "ws://other/huddle"))
        assertNull(registry.verify(proof.copy(signature = "not base64!"), "bob", TestKey.URL))
        assertNull(registry.verify(proof.copy(signature = "AAAA"), "bob", TestKey.URL))
        assertNull(registry.verify(second.proof("bob"), "bob", TestKey.URL))
    }

    @Test
    fun `name patterns limit what a key may claim`() {
        val registry = registry(first.entry("alice", "alice-*", "billing-api"))

        assertTrue(registry.allows(first.public, "alice-web"))
        assertTrue(registry.allows(first.public, "alice-"))
        assertTrue(registry.allows(first.public, "billing-api"))
        assertFalse(registry.allows(first.public, "billing-api-2"))
        assertFalse(registry.allows(first.public, "alice"))
        assertFalse(registry.allows(second.public, "billing-api"))
    }

    @Test
    fun `one owner may have several keys, each limited to its own names`() {
        val registry = registry(first.entry("simeon", "*"), second.entry("simeon", "web*"))

        assertEquals("simeon", registry.verify(second.proof("web"), "web", TestKey.URL))
        assertTrue(registry.allows(first.public, "anything"))
        assertFalse(registry.allows(second.public, "anything"))
    }

    @Test
    fun `names that two owners could both claim are refused`() {
        listOf("*" to "alice-*", "a*c" to "ab*", "web" to "web", "*-api" to "billing*").forEach { (one, other) ->
            assertFailsWith<IllegalArgumentException>("$one and $other") {
                registry(first.entry("one", one), second.entry("two", other))
            }
        }
        registry(first.entry("one", "alice-*"), second.entry("two", "bob-*"))
    }

    @Test
    fun `a broken registry is refused`() {
        listOf(
            "not json",
            "[]",
            "[${first.entry("", "a")}]",
            "[${first.entry("simeon")}]",
            "[${first.entry("simeon", "Bad Name")}]",
            "[${first.entry("a", "a")},${first.entry("b", "b")}]",
            """[{"owner":"a","key":"ed25519:AAAA","names":["a"]}]""",
            """[{"owner":"a","key":"rsa:AAAA","names":["a"]}]""",
            "[${first.entry("a", "a").replace("=\"", "\"")}]",
        ).forEach { json ->
            assertFailsWith<IllegalArgumentException>(json) { KeyRegistry.parse(json) }
        }
    }
}
