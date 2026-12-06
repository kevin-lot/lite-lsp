package me.kevinlot.lite.core

import junit.framework.TestCase

class LiteGenerationsTest : TestCase() {
    fun `test an older load does not write after a newer one`() {
        val generations = LiteGenerations()
        val old = generations.next("Cargo.toml")
        val new = generations.next("Cargo.toml")
        val written = mutableListOf<String>()
        assertTrue(generations.ifLatest("Cargo.toml", new) { written += "new" })
        assertFalse(generations.ifLatest("Cargo.toml", old) { written += "old" })
        assertEquals(listOf("new"), written)
    }

    fun `test the keys are apart`() {
        val generations = LiteGenerations()
        val a = generations.next("a")
        generations.next("b")
        assertTrue(generations.ifLatest("a", a) {})
    }
}
