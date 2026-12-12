package me.kevinlot.lite.core

import junit.framework.TestCase
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class KeptValueTest : TestCase() {
    fun `test a failure is not kept`() {
        val kept = KeptValue<String>()
        assertNull(kept.get { null })
        assertEquals("found", kept.get { "found" })
    }

    fun `test a found value is kept`() {
        val kept = KeptValue<String>()
        kept.get { "first" }
        assertEquals("first", kept.get { error("it must not search again") })
    }

    fun `test two threads search once`() {
        val kept = KeptValue<String>()
        val searches = AtomicInteger()
        val threads = (1..2).map {
            thread {
                kept.get {
                    searches.incrementAndGet()
                    Thread.sleep(200)
                    "found"
                }
            }
        }
        threads.forEach(Thread::join)
        assertEquals(1, searches.get())
    }
}
