package me.kevinlot.lite.core

import com.intellij.openapi.application.ApplicationManager
import java.util.concurrent.ConcurrentHashMap

/**
 * The loads of each key (a project root), one at a time. A change during a load starts one more load after it: the
 * running load may have read the files before the change (SECURITY-REPORT.md, S31). A burst of changes, as
 * `npm install` makes, starts one more load only, not one for each change.
 */
class LiteLoads(
    private val load: (String) -> Unit,
    private val start: (Runnable) -> Unit = { ApplicationManager.getApplication().executeOnPooledThread(it) },
) {
    private val again = ConcurrentHashMap.newKeySet<String>()
    private val running = ConcurrentHashMap.newKeySet<String>()

    /** Loads [key] again: now, or once after the load of [key] that runs. */
    fun again(key: String) {
        // first marked, then tried: a load that ends between the two sees the mark
        again += key
        if (!running.add(key)) return
        again -= key
        start { run(key) }
    }

    /** Loads [key] for the first time, unless a load of [key] runs. */
    fun first(key: String) {
        if (running.add(key)) start { run(key) }
    }

    /** The load of [key] ended: a change that came during it starts the next load. */
    private fun ended(key: String) {
        running -= key
        if (again.remove(key)) again(key)
    }

    private fun run(key: String) {
        try {
            load(key)
        } finally {
            ended(key)
        }
    }
}
