package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePathTest {
    @Test
    fun `a file is below each folder that holds it`() {
        val file = FilePath("/src/app/main.py")
        assertTrue(file.isBelow(FilePath("/src/app")))
        assertTrue(file.isBelow(FilePath("/src")))
        assertFalse("the file itself", file.isBelow(file))
        assertFalse(
            "a folder beside it",
            FilePath("/src/application/main.py").isBelow(FilePath("/src/app")),
        )
    }

    @Test
    fun `a path gives its name and its folder`() {
        val file = FilePath("/src/app/main.py")
        assertEquals("main.py", file.name)
        assertEquals(FilePath("/src/app"), file.parent)
    }

    @Test
    fun `a root contains what is below it`() {
        val file = FilePath("/src/app/main.py")
        assertTrue(ProjectRoot("/src/app").contains(file))
        assertFalse(ProjectRoot("/src/ap").contains(file))
        assertTrue(LibraryRoot("/src/app").contains(file))
        assertFalse(LibraryRoot("/src/app/main.py").contains(file))
    }
}
