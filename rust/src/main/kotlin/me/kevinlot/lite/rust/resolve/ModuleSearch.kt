package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement

/** The search of [name] in the module [mod], and in what it imports with `*` when it [hasGlobs]. */
internal data class ModuleLookup(
    val hasGlobs: Boolean,
    val mod: PsiElement,
    val name: String,
)

/** What the modules have for a name, when they import each other in a circle with `use crate::*`. */
internal class ModuleSearch {
    /** The searches that ended in a circle, until the one that started the circle ends. The oldest is the first. */
    private val ended = mutableListOf<Search>()

    /** These searches, and the ones in progress. */
    private val searches = HashMap<ModuleLookup, Search>()

    /** The depth of the first search that the current one came back to. */
    private var start = Int.MAX_VALUE

    private var depth = 0

    /** What [find] adds for [lookup]; [keep] gets it only when no search in progress can add something to it. */
    fun run(
        lookup: ModuleLookup,
        keep: (List<PsiElement>) -> Unit,
        find: (MutableList<PsiElement>) -> Unit,
    ): List<PsiElement> {
        // for a search in progress, what it has now: `once::once` needs the module `once` of its own module
        val known = searches[lookup]
        if (known != null) {
            start = minOf(start, known.start)
            return known
                .found
                .distinct()
        }
        val search = Search(lookup, depth, keep)
        val first = ended.size
        val outer = start
        searches[lookup] = search
        start = Int.MAX_VALUE
        depth++
        try {
            find(search.found)
            ended += search
            val inner = ended.subList(first, ended.size)
            if (start >= search.start) start = close(search, inner)
            // what waited for this search now waits for the same one as it
            inner.forEach { it.start = minOf(it.start, start) }
            return search
                .found
                .distinct()
        } finally {
            depth--
            start = minOf(start, outer)
            if (depth == 0) {
                ended.clear()
                searches.clear()
            }
        }
    }

    /**
     * Ends the [circle] that [search] started: it found all that the others can find, and nothing is final too. Gives
     * the depth that waits for no search.
     */
    private fun close(
        search: Search,
        circle: MutableList<Search>,
    ): Int {
        search.keep(search.found.distinct())
        if (search.found.isEmpty()) circle
            .filter { it.lookup.name == search.lookup.name }
            .forEach { it.keep(emptyList()) }
        circle.forEach { searches -= it.lookup }
        circle.clear()
        return Int.MAX_VALUE
    }

    private class Search(
        val lookup: ModuleLookup,
        var start: Int,
        val keep: (List<PsiElement>) -> Unit,
    ) {
        val found = mutableListOf<PsiElement>()
    }
}
