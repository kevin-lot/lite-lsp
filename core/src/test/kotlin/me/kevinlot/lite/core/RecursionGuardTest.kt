package me.kevinlot.lite.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RecursionGuardTest {
    @Test
    fun `a depth over the limit gives the empty value`() {
        val guard = RecursionGuard(maxDepth = 3)
        assertEquals(3, depth(guard))
        assertEquals(
            "the guard is free again",
            3,
            depth(guard),
        )
    }

    @Test
    fun `a failure frees the guard`() {
        val guard = RecursionGuard(maxDepth = 1)
        assertThrows(
            IllegalStateException::class.java,
        ) { guard.run(Unit) { error("no result") } }
        assertEquals(1, depth(guard))
    }

    @Test
    fun `two calls at each level stop at the limit of runs`() {
        val guard = RecursionGuard(maxDepth = 64, maxRuns = 100)
        assertEquals(100, runs(guard))
        assertEquals(
            "the count starts again",
            100,
            runs(guard),
        )
    }

    private fun depth(guard: RecursionGuard): Int {
        return guard.run(0) { 1 + depth(guard) }
    }

    private fun runs(guard: RecursionGuard): Int {
        return guard.run(0) { 1 + runs(guard) + runs(guard) }
    }
}
