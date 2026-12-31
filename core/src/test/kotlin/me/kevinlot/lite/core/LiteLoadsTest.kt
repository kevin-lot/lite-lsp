package me.kevinlot.lite.core

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteLoadsTest {
    @Test
    fun `a change with no load running starts a load at once`() {
        val loads = mutableListOf<EnvironmentKey>()
        val subject = LiteLoads(
            load = { loads += it },
            start = { it.run() },
        )
        subject.again(EnvironmentKey("a"))
        subject.again(EnvironmentKey("b"))
        assertEquals(listOf("a", "b"), loads.map { it.value })
    }

    /** A burst of changes during a load starts one more load after it, not one for each change. */
    @Test
    fun `changes during a load start one more load`() {
        val release = CountDownLatch(1)
        val ended = CountDownLatch(2)
        val loads = Collections.synchronizedList(mutableListOf<EnvironmentKey>())
        val threads = Collections.synchronizedList(mutableListOf<Thread>())
        val subject = LiteLoads(
            load = { key ->
                loads += key
                if (loads.size == 1) release.await(5, TimeUnit.SECONDS)
                ended.countDown()
            },
            start = { runnable -> threads += Thread(runnable).apply { start() } },
        )
        repeat(
            11,
        ) { subject.again(EnvironmentKey("root")) }
        release.countDown()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        threads
            .toList()
            .forEach { it.join(5_000) }
        assertEquals(
            listOf("root", "root"),
            loads.map { it.value },
        )
    }
}
