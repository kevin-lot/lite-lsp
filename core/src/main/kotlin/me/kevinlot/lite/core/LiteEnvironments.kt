package me.kevinlot.lite.core

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import java.util.concurrent.ConcurrentHashMap

/**
 * The base of a [LiteEnvironment]: one state [E] for each key, which is a project root or a manifest path.
 * A key loads in the background, one load at a time, and the roots of the library [libraryId] follow each load.
 */
abstract class LiteEnvironments<E : Any>(
    protected val project: Project,
    private val libraryName: String,
    private val libraryId: String,
    start: ((Runnable) -> Unit)? = null,
) : LiteEnvironment {
    companion object {
        private val LOG = logger<LiteEnvironments<*>>()
    }

    /** Bumped at each change of the loaded states: it ends the caches that depend on the libraries. */
    val modificationTracker = SimpleModificationTracker()

    /** The keys that a load started for. A load that failed starts again only when its manifest changes. */
    private val keys = ConcurrentHashMap.newKeySet<String>()
    protected val loaded = ConcurrentHashMap<String, E>()
    private val loads = start?.let { LiteLoads(::load, it) } ?: LiteLoads(::load)
    private var published: List<VirtualFile> = emptyList()

    /** The key of the state that [file] needs, or null when [file] is not for this environment. */
    protected abstract fun keyOf(file: VirtualFile): String?

    /** The roots of the library, from all the [loaded] states. */
    protected abstract fun libraryRoots(): List<VirtualFile>

    /** Reads the state of [key] from the disk. Null: there is nothing to keep, and the old state stays. */
    protected abstract fun read(key: String): E?

    /** The [keys] that the manifests or lock files at [changed] belong to. */
    protected abstract fun staleKeys(
        changed: Collection<String>,
        keys: Set<String>,
    ): Collection<String>

    override fun ensureLoadedFor(file: VirtualFile) {
        val key = keyOf(file) ?: return
        if (keys.add(key)) loads.first(key)
    }

    /** A load after the one that runs: the running load may have read the files before the change (S31). */
    override fun reload(changed: Collection<String>) = staleKeys(changed, keys).forEach(loads::again)

    /** Forgets [key]: the next file that needs it starts its load again. */
    protected fun forget(key: String) {
        keys -= key
    }

    /** Tells the platform the roots after a change of [loaded]. One call at a time, so the old roots are the last ones told. */
    @Synchronized
    protected fun publish() {
        if (!updated()) return
        modificationTracker.incModificationCount()
        val old = published
        published = libraryRoots()
        LiteLibraryRoots.changed(project, libraryName, old, published, libraryId)
    }

    /** Sets the state of [key] without a load: no file starts one after that, and a change of its manifest does. */
    protected fun put(
        key: String,
        state: E,
    ) {
        keys += key
        loaded[key] = state
        modificationTracker.incModificationCount()
    }

    /** Builds what the language reads from all the [loaded] states. False: nothing changed, and the platform is not told. */
    protected open fun updated(): Boolean = true

    private fun load(key: String) {
        try {
            loaded[key] = read(key) ?: return
            publish()
        } catch (e: Exception) {
            LOG.warn("lite: cannot load $key", e)
        }
    }
}
