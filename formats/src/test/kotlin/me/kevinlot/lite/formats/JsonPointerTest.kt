package me.kevinlot.lite.formats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonPointerTest {
    @Test
    fun `a pointer is empty or starts with a slash`() {
        assertEquals(
            JsonPointer.ROOT,
            JsonPointer.parseOrNull(""),
        )
        assertEquals(
            "/a",
            JsonPointer.parseOrNull("/a")?.value,
        )
        assertNull(JsonPointer.parseOrNull("a/b"))
        assertThrows(
            IllegalArgumentException::class.java,
        ) { val _ = JsonPointer("a/b") }
    }

    @Test
    fun `a segment with a slash is escaped and read back`() {
        val pointer = JsonPointer.of(listOf("paths", "/pets", "a~b"))
        assertEquals("/paths/~1pets/a~0b", pointer.value)
        assertEquals(
            listOf("paths", "/pets", "a~b"),
            pointer.segments,
        )
    }

    @Test
    fun `the whole file has no segment`() {
        assertEquals(
            emptyList<String>(),
            JsonPointer.ROOT.segments,
        )
    }
}
