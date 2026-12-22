package me.kevinlot.lite.scala

import me.kevinlot.lite.core.LiteCorpus
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class ScalaCorpusTest : ScalaTestCase() {
    /** LITE_SCALA_CORPUS=<dir:dir>: every Scala file lexes and parses; prints the share of names resolved, per directory. */
    @Test
    fun `corpus`() {
        val dirs = LiteCorpus.dirs("LITE_SCALA_CORPUS", testRootDisposable) ?: return
        val overRate = dirs
            .mapIndexed { i, dir -> corpus(dir, "corpus$i") }
            .count { it }
        LiteCorpus.writeTargets("LITE_SCALA_TARGETS") { targets }
        assertEquals("directories over the tolerated error rate", 0, overRate)
    }
}
