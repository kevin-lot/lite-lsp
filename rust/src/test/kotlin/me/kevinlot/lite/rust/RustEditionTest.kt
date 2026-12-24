package me.kevinlot.lite.rust

import me.kevinlot.lite.rust.cargo.RustEdition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RustEditionTest {
    @Test
    fun `an edition is a year`() {
        assertEquals(RustEdition("2024"), RustEdition.parseOrNull("2024"))
        for (written in listOf("", "21", "20211", "next")) assertNull(written, RustEdition.parseOrNull(written))
        assertThrows(IllegalArgumentException::class.java) { val _ = RustEdition("next") }
    }

    @Test
    fun `an edition names its prelude`() = assertEquals("rust_2018", RustEdition("2018").preludeModule)
}
