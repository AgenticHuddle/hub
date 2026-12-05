package dev.agentichuddle.hub

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64

/**
 * Decides whether a file may pass. Its name must be plain ASCII with an allowed extension, and its content must
 * match that extension: the file signature for the binary formats below, valid UTF-8 without NUL for the rest.
 * So `notes.txt` cannot carry an executable and `invoice.pdf` must be a PDF.
 */
object FileRules {

    /** The content of [file], decoded, and the failure that refuses it, if any. */
    fun check(file: FileUpload, config: HubConfig, ref: String?): Pair<ByteArray?, ServerFrame.Failure?> {
        val bytes = runCatching { Base64.getDecoder().decode(file.data) }.getOrNull()
            ?: return null to ServerFrame.Failure("bad_file", "The file data is not base64.", ref)
        return bytes to refusal(file.name, bytes, config, ref)
    }

    /** Why [name] with [bytes] is refused, or null if it may pass. */
    fun refusal(name: String, bytes: ByteArray, config: HubConfig, ref: String?): ServerFrame.Failure? {
        val extension = name.substringAfterLast('.', "").lowercase()
        val allowed = config.fileExtensions
        return when {
            allowed.isEmpty() -> ServerFrame.Failure("files_off", "This hub accepts no files.", ref)
            bytes.size > config.maxFileBytes ->
                ServerFrame.Failure("too_large", "Files are at most ${config.maxFileBytes} bytes.", ref)
            !NAME.matches(name) || RESERVED.matches(name) -> ServerFrame.Failure("bad_file", NAME_RULES, ref)
            extension !in allowed -> ServerFrame.Failure(
                "bad_file",
                "Files must end in one of: ${allowed.sorted().joinToString(", ") { ".$it" }}.",
                ref,
            )
            !matchesContent(extension, bytes) ->
                ServerFrame.Failure("bad_file", "The content of '$name' is not what .$extension promises.", ref)
            else -> null
        }
    }

    private fun matchesContent(extension: String, bytes: ByteArray): Boolean =
        SIGNATURES[extension]?.invoke(bytes) ?: isText(bytes)

    private fun isText(bytes: ByteArray): Boolean {
        if (bytes.any { it == 0.toByte() }) return false
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }

    private fun ByteArray.startsWith(vararg prefix: Int, at: Int = 0): Boolean =
        size >= at + prefix.size && prefix.indices.all { this[at + it] == prefix[it].toByte() }

    private fun ByteArray.startsWith(prefix: String, at: Int = 0): Boolean =
        startsWith(*prefix.map { it.code }.toIntArray(), at = at)

    @Suppress("MagicNumber")
    private val SIGNATURES: Map<String, (ByteArray) -> Boolean> = mapOf(
        "png" to { it.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) },
        "jpg" to { it.startsWith(0xFF, 0xD8, 0xFF) },
        "jpeg" to { it.startsWith(0xFF, 0xD8, 0xFF) },
        "gif" to { it.startsWith("GIF87a") || it.startsWith("GIF89a") },
        "webp" to { it.startsWith("RIFF") && it.startsWith("WEBP", at = 8) },
        "pdf" to { it.startsWith("%PDF-") },
        "zip" to { it.startsWith(0x50, 0x4B, 0x03, 0x04) },
        "gz" to { it.startsWith(0x1F, 0x8B) },
        "ogg" to { it.startsWith("OggS") },
        "wav" to { it.startsWith("RIFF") && it.startsWith("WAVE", at = 8) },
    )

    // ASCII only: no right-to-left marks, look-alike letters or wide dots can disguise the real extension.
    private val NAME = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,99}\.[A-Za-z0-9]{1,10}""")

    /** Names that Windows treats as devices, whatever the extension. */
    private val RESERVED = Regex("""(?i)(con|prn|aux|nul|com\d|lpt\d)(\..*)?""")

    private const val NAME_RULES = "File names have at most 111 characters: ASCII letters, digits, '.', '-' and " +
        "'_', starting with a letter or digit and ending in an extension."
}
