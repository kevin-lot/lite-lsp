package me.kevinlot.lite.core

import com.intellij.openapi.application.ApplicationManager
import java.util.concurrent.ConcurrentHashMap

/**
 * The loads of each key (a project root), one at a time. A change during a load starts one more load after it. The running load may have
 * read the files before the change. A burst of changes (`npm install`) starts one load only.
 */
class LiteLoads(
    private val load: (EnvironmentKey) -> Unit,
    private val start: (Runnable) -> Unit = { ApplicationManager.getApplication().executeOnPooledThread(it) },
) {
    private val again = ConcurrentHashMap.newKeySet<EnvironmentKey>()
    private val running = ConcurrentHashMap.newKeySet<EnvironmentKey>()

    /** Loads [key] again: now, or once after the load of [key] that runs. */
    fun again(key: EnvironmentKey) {
        // first marked, then tried: a load that ends between the two sees the mark
        again += key
        if (!running.add(key)) return
        again -= key
        start { run(key) }
    }

    /** The load of [key] ended: a change that came during it starts the next load. */
    private fun ended(key: EnvironmentKey) {
        running -= key
        if (again.remove(key)) again(key)
    }

    private fun run(key: EnvironmentKey) {
        try {
            load(key)
        } finally {
            ended(key)
        }
    }
}
