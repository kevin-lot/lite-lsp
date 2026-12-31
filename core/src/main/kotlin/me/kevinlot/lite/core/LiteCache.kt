package me.kevinlot.lite.core

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker

/**
 * Tells which code never changes during a session (dependencies, standard library) and what invalidates that knowledge
 * (e.g. a new crate graph, a new classpath).
 */
interface LibraryOracle {
    fun tracker(e: PsiElement): ModificationTracker

    /** By default, whether the file of [e] is in a library of the project. */
    fun isLibrary(e: PsiElement): Boolean {
        val file = e.containingFile?.originalFile?.virtualFile ?: return false
        return ProjectFileIndex
            .getInstance(e.project)
            .isInLibrary(file)
    }

    /**
     * Libraries the platform does not know as such (cheap, file-based: used inside search scopes). Default: none, the
     * project's library roots already cover them.
     */
    fun isLibraryFile(
        project: Project,
        file: VirtualFile,
    ): Boolean {
        return false
    }
}

/**
 * Limits a recursive resolver (cyclic imports, `typealias A = A`). The limit of runs is for a resolver that calls
 * itself two times: the depth alone lets the work double at each level.
 */
class RecursionGuard(
    private val maxDepth: Int = 64,
    private val maxRuns: Int = Int.MAX_VALUE,
) {
    private val state = ThreadLocal.withInitial { State() }

    fun enter(): Boolean {
        val s = state.get()
        if (s.depth == 0) s.runs = 0
        if (s.depth >= maxDepth || s.runs >= maxRuns) return false
        s.depth++
        s.runs++
        return true
    }

    fun exit() {
        state.get().depth--
    }

    inline fun <T> run(
        empty: T,
        block: () -> T,
    ): T {
        if (!enter()) return empty
        try {
            return block()
        } finally {
            exit()
        }
    }

    private class State {
        var depth = 0
        var runs = 0
    }
}

object LiteCache {
    private val IN_PROGRESS = ThreadLocal.withInitial { HashSet<Computation>() }

    /**
     * Memoizes [compute] on [e]. Results computed for library code survive edits of the project (that is what keeps
     * resolution fast while typing); project code is recomputed after any change.
     */
    fun <T> cached(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        oracle: LibraryOracle,
        compute: () -> T,
    ): T {
        return CachedValuesManager.getCachedValue(
            e,
            key,
        ) {
            val value = compute()
            val trackers = dependencies(e, oracle)
            CachedValueProvider.Result.create(value, *trackers)
        }
    }

    /**
     * Like [cached], but a computation that needs its own result (`val x = x.y`, cyclic imports) gets [onCycle] instead
     * of re-entering the cache (which the platform reports as an error).
     */
    fun <T> cachedNonRecursive(
        e: PsiElement,
        key: Key<CachedValue<T>>,
        oracle: LibraryOracle,
        onCycle: T,
        compute: () -> T,
    ): T {
        val marker = Computation(e, key)
        val inProgress = IN_PROGRESS.get()
        if (marker in inProgress) return onCycle
        inProgress += marker
        try {
            return cached(e, key, oracle, compute)
        } finally {
            inProgress -= marker
        }
    }

    fun dependencies(
        e: PsiElement,
        oracle: LibraryOracle,
    ): Array<Any> {
        val roots = ProjectRootModificationTracker.getInstance(e.project)
        val own = oracle.tracker(e)
        if (oracle.isLibrary(e)) return arrayOf(roots, own)
        return arrayOf(
            PsiModificationTracker.MODIFICATION_COUNT,
            roots,
            own,
        )
    }

    private data class Computation(
        val element: PsiElement,
        val key: Key<*>,
    )
}
