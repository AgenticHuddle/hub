package dev.agentichuddle.hub

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Which key belongs to whom, and which agent names that owner may use. Read from the JSON file in
 * `HUDDLE_KEYS_FILE`. Every name has at most one owner: a registry that says otherwise is refused.
 */
class KeyRegistry private constructor(private val entries: List<Entry>) {

    @Serializable
    private data class Entry(val owner: String, val key: String, val names: List<String>)

    private val publicKeys: Map<String, Pair<String, PublicKey>> =
        entries.associate { it.key to (it.owner to publicKey(it.key)) }

    /** The owner of the key in [hello], if the key is registered and signed exactly this [name] and [url]. */
    fun verify(hello: SignedHello, name: String, url: String): String? {
        val (owner, publicKey) = publicKeys[hello.key] ?: return null
        val signed = "huddle-hello-v1\n${hello.nonce}\n$name\n$url".toByteArray()
        val valid = try {
            val verifier = Signature.getInstance(ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(signed)
            verifier.verify(Base64.getDecoder().decode(hello.signature))
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
        return owner.takeIf { valid }
    }

    /** Whether the entry of [key] covers [name]. An owner's other keys do not widen it. */
    fun allows(key: String, name: String): Boolean = entries.any { entry ->
        entry.key == key && entry.names.any { matches(it, name) }
    }

    companion object {
        private const val ALGORITHM = "Ed25519"
        private const val KEY_PREFIX = "ed25519:"
        private const val KEY_BYTES = 32

        /** The DER header that turns a raw Ed25519 key into the X.509 form the JDK reads. */
        private val X509_HEADER =
            byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

        private val PATTERN = Regex("[a-z0-9_*-]+")

        /** Throws [IllegalArgumentException] for anything the hub could not enforce unambiguously. */
        fun parse(json: String): KeyRegistry {
            // A SerializationException is an IllegalArgumentException.
            val entries = huddleJson.decodeFromString(ListSerializer(Entry.serializer()), json)
            require(entries.isNotEmpty()) { "The keys file lists no keys." }
            entries.forEach { entry ->
                require(entry.owner.isNotBlank()) { "Every key needs an owner." }
                require(entry.names.isNotEmpty() && entry.names.all(PATTERN::matches)) {
                    "'${entry.owner}' needs name patterns made of lower-case letters, digits, '-', '_' and '*'."
                }
            }
            require(entries.distinctBy { it.key }.size == entries.size) { "A key is listed twice." }
            entries.forEachIndexed { index, one ->
                entries.drop(index + 1).filter { it.owner != one.owner }.forEach { other ->
                    requireDisjoint(one, other)
                }
            }
            return KeyRegistry(entries)
        }

        private fun requireDisjoint(one: Entry, other: Entry) {
            one.names.forEach { pattern ->
                val clash = other.names.firstOrNull { overlap(pattern, it) }
                require(clash == null) {
                    "'${one.owner}' ($pattern) and '${other.owner}' ($clash) could both claim the same name."
                }
            }
        }

        /** Whether some name matches both patterns. */
        private fun overlap(one: String, other: String): Boolean = when {
            one.isEmpty() -> other.all { it == '*' }
            other.isEmpty() -> one.all { it == '*' }
            one[0] == '*' -> overlap(one.drop(1), other) || overlap(one, other.drop(1))
            other[0] == '*' -> overlap(other, one)
            else -> one[0] == other[0] && overlap(one.drop(1), other.drop(1))
        }

        private fun matches(pattern: String, name: String): Boolean =
            Regex(pattern.split('*').joinToString(".*", transform = Regex::escape)).matches(name)

        private fun publicKey(key: String): PublicKey {
            require(key.startsWith(KEY_PREFIX)) { "Keys have the form $KEY_PREFIX<base64>, not '$key'." }
            val encoded = key.removePrefix(KEY_PREFIX)
            val raw = Base64.getDecoder().decode(encoded)
            // Keys are compared as text, so a shortened spelling would load and then never match.
            require(raw.size == KEY_BYTES && Base64.getEncoder().encodeToString(raw) == encoded) {
                "'$key' is not an Ed25519 public key. Copy it exactly as the headset prints it."
            }
            return KeyFactory.getInstance(ALGORITHM).generatePublic(X509EncodedKeySpec(X509_HEADER + raw))
        }
    }
}
