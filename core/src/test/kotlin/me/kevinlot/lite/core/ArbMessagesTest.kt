package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ArbMessagesTest {
    private val text = """
        {
          "@@locale": "en",
          "title": "Home",
          "@title": { "placeholders": { "name": {} } },
          "list": [{ "in": 1 }],
          "quote": "a \" { b",
          "": "empty",
          "@": {},
          "last" : "a value"
        }
        """
        .trimIndent()

    @Test
    fun `described names are without their sign`() {
        val described = ArbMessages(text).described
        assertEquals(
            listOf("title"),
            described.map { it.text },
        )
        assertEquals(
            listOf("title"),
            described.map { it.range.substring(text) },
        )
    }

    @Test
    fun `messages are the keys of the top level`() {
        val messages = ArbMessages(text).messages
        assertEquals(
            listOf("title", "list", "quote", "last"),
            messages.map { it.text },
        )
        assertEquals(
            messages.map { it.text },
            messages.map { it.range.substring(text) },
        )
    }
}
