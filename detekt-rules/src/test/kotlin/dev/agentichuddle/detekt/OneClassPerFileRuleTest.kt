package dev.agentichuddle.detekt

import dev.detekt.api.Config
import dev.detekt.test.lint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OneClassPerFileRuleTest {

    private fun messagesFor(code: String): List<String> =
        OneClassPerFileRule(Config.empty).lint(code).map { it.message }

    @Test
    fun `a file with one class plus top-level functions produces no finding`() {
        val code = """
            package sample

            val answer = 42

            class Only

            fun helper(): List<String> = emptyList()
        """.trimIndent()

        assertTrue(messagesFor(code).isEmpty())
    }

    @Test
    fun `a file with two top-level classes produces one finding naming the second class`() {
        val code = """
            package sample

            class First

            class Second
        """.trimIndent()

        val messages = messagesFor(code)

        assertEquals(1, messages.size)
        assertTrue("Second" in messages.single())
        assertTrue("First" !in messages.single())
    }

    @Test
    fun `a file with a class and a top-level object produces one finding`() {
        val code = """
            package sample

            class Service

            object Registry
        """.trimIndent()

        val messages = messagesFor(code)

        assertEquals(1, messages.size)
        assertTrue("Registry" in messages.single())
    }

    @Test
    fun `a sealed interface with nested classes and a companion object produces no finding`() {
        val code = """
            package sample

            sealed interface Frame {
                class Hello : Frame
                data class Send(val text: String) : Frame
                object Who : Frame
                companion object {
                    const val KEY = "key"
                }
            }
        """.trimIndent()

        assertTrue(messagesFor(code).isEmpty())
    }

    @Test
    fun `the rule set provider exposes the rule under the huddle id`() {
        val provider = HuddleRuleSetProvider()

        assertEquals("huddle", provider.ruleSetId.value)
        assertEquals(1, provider.instance().rules.size)
    }
}
