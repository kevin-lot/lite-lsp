package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VfsUrlTest {
    @Test
    fun `a folder contains what is below it`() {
        val folder = VfsUrl("file:///src/lib")
        assertTrue(folder.contains(folder.child("a.rs")))
        assertFalse(folder.contains(folder))
        assertFalse(
            "a folder beside it",
            folder.contains(VfsUrl("file:///src/library/a.rs")),
        )
    }

    @Test
    fun `a path is not an address`() {
        assertNull(VfsUrl.parseOrNull("/src/lib.rs"))
        assertThrows(
            IllegalArgumentException::class.java,
        ) { val _ = VfsUrl("/src/lib.rs") }
        assertEquals(
            VfsUrl("temp:///src"),
            VfsUrl.parseOrNull("temp:///src"),
        )
    }
}
