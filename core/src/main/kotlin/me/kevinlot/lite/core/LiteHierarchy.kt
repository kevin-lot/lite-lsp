package me.kevinlot.lite.core

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.util.Processor

/**
 * Supertypes and overrides of one language, both ways. Every function answers "none" for what is not its language's.
 */
interface LiteHierarchy {
    companion object {
        /**
         * Whether [element] is in a writable file of the project's content, not of a library: a rename may change it.
         */
        fun isOwn(element: PsiElement): Boolean {
            if (!element.isWritable) return false
            val file = element.containingFile?.virtualFile ?: return false
            val index = ProjectFileIndex.getInstance(element.project)
            return index.isInContent(file) && !index.isInLibrary(file)
        }

        /**
         * The members that [declared] gives in the nearest [supertypes] of [type]: a branch stops at the first type
         * that has one.
         */
        fun <T : PsiElement, M : PsiElement> nearest(
            type: T,
            supertypes: (T) -> List<T>,
            declared: (T) -> List<M>,
        ): List<M> {
            val seen = hashSetOf(type)

            fun above(current: T): List<M> {
                return supertypes(current)
                    .filter(seen::add)
                    .flatMap { parent -> declared(parent).ifEmpty { above(parent) } }
            }
            return above(type).distinct()
        }

        /** All that [step] reaches from [start], the nearest first, each one once. */
        fun <T : PsiElement> reachable(
            start: T,
            step: (T) -> List<T>,
        ): Set<T> {
            val found = LinkedHashSet<T>()
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) queue += step(queue.removeFirst()).filter(found::add)
            return found
        }

        /** The elements of [scope] that refer to [element]. */
        fun users(
            element: PsiElement,
            scope: SearchScope,
        ): List<PsiElement> {
            return ReferencesSearch
                .search(element, scope)
                .findAll()
                .map { it.element }
        }
    }

    /** Types that extend or implement [type], directly or not. */
    fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement>

    /**
     * Whether [element] is a member this language declares in a type: the ones a rename follows through the overrides.
     */
    fun isMember(element: PsiElement): Boolean

    /** Nearest members of the supertypes that [member] overrides or implements. */
    fun overridden(member: PsiElement): List<PsiElement>

    /** Members of the [inheritors] of the owner of [member] that override or implement it. */
    fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<PsiElement>

    /** Every member that [member] overrides or implements, up to the top of its chain. */
    fun ancestors(member: PsiElement): Set<PsiElement> {
        return reachable(member, ::overridden)
    }

    /**
     * The declaration at the top of the override chain of [member] in the project's own files, or [member] itself: a
     * rename never starts from a library member (a `.d.ts` of `node_modules`, a venv), which is often writable.
     */
    fun root(member: PsiElement): PsiElement {
        val seen = HashSet<PsiElement>()
        return generateSequence(
            member,
        ) { current -> overridden(current).firstOrNull { isOwn(it) && seen.add(it) } }
            .last()
    }
}

/** Go to Implementation: the subtypes of a type, the overrides of a member. */
abstract class LiteImplementationSearcher(
    private val hierarchy: LiteHierarchy,
) : QueryExecutorBase<PsiElement, DefinitionsScopedSearch.SearchParameters>(
    true,
) {
    override fun processQuery(
        parameters: DefinitionsScopedSearch.SearchParameters,
        consumer: Processor<in PsiElement>,
    ) {
        val element = parameters.element
        val found = hierarchy.inheritors(element, parameters.scope) + hierarchy.overriders(element, parameters.scope)
        val _ = found.all(consumer::process)
    }
}

/** Renaming a member renames its whole override chain, from the declaration at its top. */
abstract class LiteOverrideRenameProcessor(
    private val hierarchy: LiteHierarchy,
) : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean {
        return hierarchy.isMember(element)
    }

    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
    ) {
        hierarchy
            .overriders(element, element.useScope)
            .filter(LiteHierarchy::isOwn)
            .forEach { allRenames[it] = newName }
    }

    /**
     * The top of the chain, from [element] when it is the project's own. The top can be a library member (a venv). Then
     * the rename starts from the project's member at the caret, or does not start: no library file changes.
     */
    override fun substituteElementToRename(
        element: PsiElement,
        editor: Editor?,
    ): PsiElement? {
        if (LiteHierarchy.isOwn(element)) return hierarchy.root(element)
        val own = editor?.let(::memberAtCaret) ?: return null
        return hierarchy.root(own)
    }

    /** The project's own member whose name holds the caret of [editor]. */
    private fun memberAtCaret(editor: Editor): PsiElement? {
        val project = editor.project ?: return null
        val file = PsiDocumentManager
            .getInstance(project)
            .getPsiFile(editor.document)
            ?: return null
        val leaf = file.findElementAt(editor.caretModel.offset) ?: return null
        return generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile }
            .firstOrNull { it is PsiNamedElement && hierarchy.isMember(it) && leaf.textRange.contains(it.textOffset) }
            ?.takeIf(LiteHierarchy::isOwn)
    }
}
