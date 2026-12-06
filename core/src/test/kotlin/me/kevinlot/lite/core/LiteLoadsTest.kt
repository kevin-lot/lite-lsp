package me.kevinlot.lite.core

import junit.framework.TestCase
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LiteLoadsTest : TestCase() {
    fun `test a change with no load running starts a load at once`() {
        val loads = mutableListOf<String>()
        val subject = LiteLoads(load = { loads += it }, start = { it.run() })
        subject.again("a")
        subject.again("b")
        assertEquals(listOf("a", "b"), loads)
    }

    /** S31: a burst of changes during a load starts one more load after it, not one for each change. */
    fun `test changes during a load start one more load`() {
        val release = CountDownLatch(1)
        val ended = CountDownLatch(2)
        val loads = Collections.synchronizedList(mutableListOf<String>())
        val threads = Collections.synchronizedList(mutableListOf<Thread>())
        val subject = LiteLoads(
            load = { key ->
                loads += key
                if (loads.size == 1) release.await(5, TimeUnit.SECONDS)
                ended.countDown()
            },
            start = { runnable -> threads += Thread(runnable).apply { start() } },
        )
        subject.first("root")
        repeat(10) { subject.again("root") }
        subject.first("root")
        release.countDown()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        threads.toList().forEach { it.join(5_000) }
        assertEquals(listOf("root", "root"), loads)
    }
}
