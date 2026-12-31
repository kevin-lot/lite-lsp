package me.kevinlot.lite.markdown

import com.intellij.util.io.DigestUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DiagramKeyTest {
    @Test
    fun `a SHA-1 is a key`() {
        val hash = DigestUtil.sha1Hex("graph TD")
        assertEquals(
            hash,
            DiagramKey.parseOrNull(hash)?.value,
        )
    }

    @Test
    fun `another text is not a key`() {
        for (text in listOf(
            "",
            "k",
            "../a",
            "g".repeat(40),
            "a".repeat(41),
        )) assertNull(text, DiagramKey.parseOrNull(text))
        assertThrows(
            IllegalArgumentException::class.java,
        ) { val _ = DiagramKey("../a") }
    }
}
