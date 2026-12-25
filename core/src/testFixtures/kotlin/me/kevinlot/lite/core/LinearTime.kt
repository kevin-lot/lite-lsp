package me.kevinlot.lite.core

import java.lang.management.ManagementFactory
import org.junit.Assert.assertTrue

/** A hostile [text] that grows, such as a number of levels: the work on it must take a time that grows as its size, up to [size]. */
class LinearTime(
    private val size: Int,
    private val from: Int = size / 4,
    private val text: (Int) -> String,
) {
    /**
     * Fails when [time], in ms, grows faster than the size. A ratio of two times, not a limit in ms: a slow machine makes both slower. The
     * best of 3 runs, and 100 ms of margin for the short times. From a quarter of the size, a square takes 16 times more: far from the
     * limit of 6.
     */
    fun check(time: (String) -> Long) {
        val small = text(from)
        val large = text(size)
        val smallTime = (1..3).minOf { time(small) }
        val largeTime = (1..3).minOf { time(large) }
        val limit = 1.5 * size / from * smallTime + 100
        assertTrue(
            "'${large.take(20)}': $smallTime ms for ${small.length} characters, then $largeTime ms for ${large.length}",
            largeTime < limit,
        )
    }
}

/** The CPU time of [work] on this thread, in ms: the other programs of the machine do not count. */
fun cpuTime(work: () -> Unit): Long {
    val threads = ManagementFactory.getThreadMXBean()
    val start = threads.currentThreadCpuTime
    work()
    return (threads.currentThreadCpuTime - start) / 1_000_000
}
