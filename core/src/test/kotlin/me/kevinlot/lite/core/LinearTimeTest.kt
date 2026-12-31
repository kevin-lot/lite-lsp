package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The times are computed from the length, not measured: the result does not depend on the machine. */
class LinearTimeTest {
    private val line = LinearTime(2_000) { "[".repeat(it) }

    @Test
    fun `a slow run among the three does not count`() {
        val runs = mutableMapOf<Int, Int>()
        line.check { text -> if (runs.merge(text.length, 1, Int::plus) == 2) 60_000 else text.length.toLong() }
        assertEquals(mapOf(500 to 3, 2_000 to 3), runs)
    }

    @Test
    fun `a time that grows as the length passes`() {
        line.check { it.length.toLong() }
    }

    @Test
    fun `a time that grows as the square of the length fails`() {
        val error = assertThrows(
            AssertionError::class.java,
        ) { line.check { it.length.toLong() * it.length / 1_000 } }
        assertEquals(
            "'${"[".repeat(20)}': 250 ms for 500 characters, then 4000 ms for 2000",
            error.message,
        )
    }

    @Test
    fun `the CPU time does not count a wait`() {
        assertTrue(cpuTime { Thread.sleep(300) } < 200)
    }

    /** A list of nested levels: its indentation makes the text grow as the square of the levels. */
    @Test
    fun `the limit follows the size, not the length of the text`() {
        val levels = LinearTime(80) { "[".repeat(it * it) }
        assertThrows(
            AssertionError::class.java,
        ) { levels.check { it.length.toLong() } }
    }

    @Test
    fun `the margin accepts the noise of short times`() {
        line.check { if (it.length == 500) 1 else 90 }
    }
}
