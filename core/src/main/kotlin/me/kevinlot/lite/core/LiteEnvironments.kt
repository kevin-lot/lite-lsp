package me.kevinlot.lite.core

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.AdditionalLibraryRootsListener
import com.intellij.openapi.util.SimpleModificationTracker
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import java.util.concurrent.ConcurrentHashMap
import org.jetbrains.annotations.TestOnly

/**
 * The base of a [LiteEnvironment]: one state [E] for each key, which is a project root or a manifest path. A key loads
 * in the background, one load at a time, and the roots of the library [libraryId] follow each load.
 */
abstract class LiteEnvironments<E : Any>(
    protected val project: Project,
    private val libraryName: String,
    private val libraryId: LibraryId,
    start: ((Runnable) -> Unit)? = null,
) : LiteEnvironment {
    companion object {
        private val LOG = logger<LiteEnvironments<*>>()
    }

    /** Bumped at each change of the loaded states: it ends the caches that depend on the libraries. */
    val modificationTracker = SimpleModificationTracker()

    /**
     * The keys whose last load failed, or left no state or a part of one: the next file that needs one starts its load
     * again.
     */
    private val failed = ConcurrentHashMap.newKeySet<EnvironmentKey>()

    /** The keys that a load started for: a change of their manifest starts one more. */
    private val keys = ConcurrentHashMap.newKeySet<EnvironmentKey>()

    protected val loaded = ConcurrentHashMap<EnvironmentKey, E>()
    private val loads = start?.let { LiteLoads(::load, it) } ?: LiteLoads(::load)
    private var published: List<VirtualFile> = emptyList()

    /** The key of the state that [file] needs, or null when [file] is not for this environment. */
    protected abstract fun keyOf(file: VirtualFile): EnvironmentKey?

    /** The libraries of all the [loaded] states. [find] gives the file at an address, or null when there is none. */
    abstract fun libraries(find: (VfsUrl) -> VirtualFile?): List<LiteLibrary>

    /** Reads the state of [key] from the disk. Null or a failure: there is nothing to keep, and the old state stays. */
    protected abstract fun read(key: EnvironmentKey): Outcome<E?, LiteFailure>

    /** The [keys] that the manifests or lock files at [changed] belong to. */
    protected abstract fun staleKeys(
        changed: Collection<FilePath>,
        keys: Set<EnvironmentKey>,
    ): Collection<EnvironmentKey>

    /**
     * Forgets every state, at the end of a test. The tests of a module share one project, so a state that a test set
     * must not reach the next one.
     */
    @TestOnly
    open fun clearForTests() {
        keys.clear()
        failed.clear()
        loaded.clear()
        publishNow()
    }

    override fun ensureLoadedFor(file: VirtualFile) {
        val key = keyOf(file) ?: return
        // after a load that runs, when the key was forgotten during it: that load does not count
        if (keys.add(key) || failed.remove(key)) loads.again(key)
    }

    /** A load after the one that runs: the running load may have read the files before the change. */
    override fun reload(changed: Collection<FilePath>) {
        staleKeys(changed, keys).forEach(loads::again)
    }

    /** The loads of the keys in [folders] start again: each `read` sees what is left of its project. */
    override fun removed(folders: Collection<FilePath>) {
        keys
            .filter { key ->
                val path = FilePath(FileUtil.toSystemIndependentName(
                    key.value,
                ))
                folders.any { path == it || path.isBelow(it) }
            }
            .forEach(loads::again)
    }

    /** Removes the state of [key], whose manifest is gone. The key stays: a manifest that comes back loads it again. */
    protected fun drop(key: EnvironmentKey) {
        loaded -= key
    }

    /** Forgets [key]: the next file that needs it starts its load again. */
    protected fun forget(key: EnvironmentKey) {
        keys -= key
    }

    /** Whether [state] has all that its project gives. False: the next file that needs it starts its load again. */
    protected open fun isWhole(state: E): Boolean {
        return true
    }

    /** Tells the platform the roots at once, where a test cannot wait for the event queue. */
    @TestOnly
    protected fun publishNow() {
        publish { old, new ->
            WriteAction.run<RuntimeException> {
                AdditionalLibraryRootsListener.fireAdditionalLibraryChanged(
                    project,
                    libraryName,
                    old,
                    new,
                    libraryId.value,
                )
            }
        }
    }

    /** Sets the state of [key] without a load: no file starts one after that, and a change of its manifest does. */
    protected fun put(
        key: EnvironmentKey,
        state: E,
    ) {
        keys += key
        loaded[key] = state
        modificationTracker.incModificationCount()
    }

    /**
     * Builds what the language reads from all the [loaded] states. False: nothing changed, and the platform is not
     * told.
     */
    protected open fun updated(): Boolean {
        return true
    }

    /** Puts the state that a load of [key] gave, which may be none, in the place of [before]. */
    private fun keep(
        key: EnvironmentKey,
        before: E?,
        read: E?,
    ) {
        read?.let { loaded[key] = it }
        val after = loaded[key]
        failed -= key
        if (after == null || !isWhole(after)) failed += key
        if (after !== before) publish { old, new -> LiteLibraryRoots.changed(
            project,
            libraryName,
            old,
            new,
            libraryId,
        ) }
        // a state that is gone covered other files (the members of a workspace): they find their own key
        if (before != null && after == null && !project.isDisposed) {
            FileEditorManager
                .getInstance(project)
                .openFiles
                .forEach(::ensureLoadedFor)
        }
    }

    private fun load(key: EnvironmentKey) {
        val before = loaded[key]
        when (val read = read(key)) {
            is Outcome.Err -> {
                failed += key
                LOG.warn("lite: cannot load $key: ${read.failure.message}")
            }
            is Outcome.Ok -> keep(key, before, read.value)
        }
    }

    /**
     * Gives [tell] the roots after a change of [loaded]. One call at a time, so the old roots are the last ones told.
     */
    @Synchronized
    private fun publish(tell: (List<VirtualFile>, List<VirtualFile>) -> Unit) {
        if (!updated()) return
        modificationTracker.incModificationCount()
        val old = published
        val files = VirtualFileManager.getInstance()
        published = libraries { files.refreshAndFindFileByUrl(it.value) }.flatMap { it.sourceRoots + it.binaryRoots }
        tell(old, published)
    }
}
