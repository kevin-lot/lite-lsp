package me.kevinlot.lite.core

import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test

class KeptValueTest {
    @Test
    fun `a failure is not kept`() {
        val kept = KeptValue<String>()
        val failure = Outcome.Err(LiteFailure.RunTool(
            "rustc",
            "no process",
        ))
        assertEquals(failure, kept.get { failure })
        assertEquals(
            Outcome.Ok(null),
            kept.get { Outcome.Ok(null) },
        )
        assertEquals(
            Outcome.Ok("found"),
            kept.get { Outcome.Ok("found") },
        )
    }

    @Test
    fun `a found value is kept`() {
        val kept = KeptValue<String>()
        assertEquals(
            Outcome.Ok("first"),
            kept.get { Outcome.Ok("first") },
        )
        assertEquals(
            Outcome.Ok("first"),
            kept.get<LiteFailure> { error("it must not search again") },
        )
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
                    Outcome.Ok("found")
                }
            }
        }
        threads.forEach(Thread::join)
        assertEquals(1, searches.get())
    }
}
