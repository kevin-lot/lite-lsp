package me.kevinlot.lite.core

import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeptValueTest {
    @Test
    fun `a failure is not kept`() {
        val kept = KeptValue<String>()
        assertNull(kept.get { null })
        assertEquals("found", kept.get { "found" })
    }

    @Test
    fun `a found value is kept`() {
        val kept = KeptValue<String>()
        assertEquals("first", kept.get { "first" })
        assertEquals("first", kept.get { error("it must not search again") })
    }

    @Test
    fun `two threads search once`() {
        val kept = KeptValue<String>()
        val searches = AtomicInteger()
        val threads = (1..2).map {
            thread {
                val _ = kept.get {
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
