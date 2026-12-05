package dev.agentichuddle.hub

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileRulesTest {

    private val config = HubConfig()
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    private val exe = "MZ".toByteArray() + ByteArray(64)

    private fun code(name: String, bytes: ByteArray, config: HubConfig = this.config) =
        FileRules.refusal(name, bytes, config, null)?.code

    @Test
    fun `text and files whose content matches their extension pass`() {
        assertNull(code("notes.md", "# Hi ✓\n".toByteArray()))
        assertNull(code("Shot-1.PNG", png))
        assertNull(code("doc.pdf", "%PDF-1.7\n".toByteArray()))
    }

    @Test
    fun `ogg and wav audio pass only with their own signature`() {
        val audio = HubConfig(fileExtensions = setOf("ogg", "wav"))
        val ogg = "OggS".toByteArray() + ByteArray(16)
        val wav = "RIFF".toByteArray() + ByteArray(4) + "WAVEfmt ".toByteArray() + ByteArray(8)
        val webp = "RIFF".toByteArray() + ByteArray(4) + "WEBPVP8 ".toByteArray()

        assertNull(code("voice.ogg", ogg, audio))
        assertNull(code("voice.wav", wav, audio))
        assertEquals("bad_file", code("voice.wav", webp, audio))
        assertEquals("bad_file", code("voice.ogg", wav, audio))
        assertEquals("bad_file", code("voice.ogg", exe, audio))
    }

    @Test
    fun `content that does not match the extension is refused`() {
        assertEquals("bad_file", code("photo.png", exe))
        assertEquals("bad_file", code("readme.txt", exe))
        assertEquals("bad_file", code("readme.txt", byteArrayOf(0xC3.toByte(), 0x28)))
        assertEquals("bad_file", code("invoice.exe.pdf", exe))
    }

    @Test
    fun `names that hide their extension or leave the folder are refused`() {
        listOf(
            "tool.exe", "report.pdf.exe", "../x.txt", "a/b.txt", "a\\b.txt", ".env", "noextension",
            "evil\u202Etxt.exe", "file .txt", "con.txt", "LPT1.md", "x.txt.", "photo\uFF0Epng",
        ).forEach { assertEquals("bad_file", code(it, "x".toByteArray()), it) }
    }

    @Test
    fun `size and the configured extensions decide`() {
        val small = HubConfig(maxFileBytes = 3, fileExtensions = setOf("bin", "txt"))

        assertEquals("too_large", code("a.txt", "abcd".toByteArray(), small))
        assertNull(code("a.bin", "abc".toByteArray(), small))
        assertEquals("bad_file", code("a.md", "abc".toByteArray(), small))
        assertEquals("files_off", code("a.txt", "abc".toByteArray(), HubConfig(fileExtensions = emptySet())))
    }
}
