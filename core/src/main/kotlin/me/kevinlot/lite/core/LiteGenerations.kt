package me.kevinlot.lite.core

/**
 * The order of the loads of one key (a manifest, a project root). A reload starts a new load while an old one can still
 * run, and the older result must not write last (SECURITY-REPORT.md, S31, S32).
 */
class LiteGenerations {
    private val latest = HashMap<String, Long>()

    /** Runs [write] when no load of [key] started after the load [number]; true when it ran. */
    @Synchronized
    fun ifLatest(
        key: String,
        number: Long,
        write: () -> Unit,
    ): Boolean {
        if (latest[key] != number) return false
        write()
        return true
    }

    /** The number of a load of [key] that starts now, before it reads its files: greater than the ones before it. */
    @Synchronized
    fun next(key: String): Long {
        val number = (latest[key] ?: 0) + 1
        latest[key] = number
        return number
    }
}
