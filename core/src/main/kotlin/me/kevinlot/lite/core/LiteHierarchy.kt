package me.kevinlot.lite.core

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.CachedValue
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.util.Processor

/**
 * Supertypes and overrides, both ways. A language says what its types and its members are, and which member [overrides]
 * another one. The [oracle] keeps what a member overrides; without it, nothing is kept.
 */
abstract class LiteHierarchy(
    private val oracle: LibraryOracle? = null,
) {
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

    private val key = Key.create<CachedValue<List<PsiElement>>>("lite.overridden")

    /** The types that name [type] as a supertype in [user], an element that refers to [type]. */
    protected abstract fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement>

    /** Whether other types can extend or implement [element]. */
    protected abstract fun isType(element: PsiElement): Boolean

    /** The members that [type] declares: at least the ones that [member] can override, or that can override it. */
    protected abstract fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<PsiElement>

    /** Whether [member] overrides or implements [base], a member of a supertype of its owner. */
    protected abstract fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean

    /** The type that declares [member], or null when this language declares no member there. */
    abstract fun ownerOf(member: PsiElement): PsiElement?

    /** The types that [type] extends or implements itself, the nearest first. */
    protected abstract fun supertypes(type: PsiElement): List<PsiElement>

    /** Every member that [member] overrides or implements, up to the top of its chain. */
    fun ancestors(member: PsiElement): Set<PsiElement> {
        return reachable(member, ::overridden)
    }

    /**
     * The members of the project that must keep the name of [member]: what it overrides, what overrides it, and the
     * same for each one of them. A library member never changes, and does not link two families.
     */
    fun family(member: PsiElement): Set<PsiElement> {
        return reachable(
            member,
        ) { next -> (overridden(next) + overriders(next, next.useScope) + twins(next)).filter(::isOwn) } - member
    }

    /** Types that extend or implement [type], directly or not. */
    open fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        return reachable(
            type,
        ) { next -> if (isType(next)) direct(next, scope) else emptyList() }.toList()
    }

    /**
     * Whether [element] is a member this language declares in a type: the ones a rename follows through the overrides.
     */
    open fun isMember(element: PsiElement): Boolean {
        return ownerOf(element) != null
    }

    /** Nearest members of the supertypes that [member] overrides or implements. */
    fun overridden(member: PsiElement): List<PsiElement> {
        if (!isMember(member)) return emptyList()
        if (oracle == null) return findOverridden(member)
        return LiteCache.cachedNonRecursive(
            member,
            key,
            oracle,
            emptyList(),
        ) { findOverridden(member) }
    }

    /** Members of the [inheritors] of the owner of [member] that override or implement it. */
    fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        val owner = ownerOf(member) ?: return emptyList()
        return inheritors(owner, scope)
            .flatMap { members(it, member) }
            .filter { overrides(it, member) }
            .distinct()
    }

    /** The types that name [type] as a supertype themselves. */
    protected open fun direct(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        return users(type, scope).flatMap { inheritorsAt(it, type) }
    }

    /** The members beside [member] that are one name with it: a getter and its setter, or overloads. */
    protected open fun twins(member: PsiElement): List<PsiElement> {
        return emptyList()
    }

    private fun findOverridden(member: PsiElement): List<PsiElement> {
        val owner = ownerOf(member) ?: return emptyList()
        return nearest(
            owner,
            ::supertypes,
        ) { type -> members(type, member).filter { overrides(member, it) } }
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

/** Renaming a member renames its whole family: all that it overrides, and all that overrides it. */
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
        val family = hierarchy.family(element)
        (family + element).forEach { allRenames[it] = nameOf(it, newName) }
        // a member of another language (a Java interface) has its own overrides to rename
        family
            .filterNot(hierarchy::isMember)
            .forEach { forElement(it).prepareRenaming(it, newName, allRenames) }
    }

    /**
     * [element] when it is the project's own. It can be a library member (a venv). Then the rename starts from the
     * project's member at the caret, or does not start: no library file changes.
     */
    override fun substituteElementToRename(
        element: PsiElement,
        editor: Editor?,
    ): PsiElement? {
        if (LiteHierarchy.isOwn(element)) return element
        return editor?.let(::memberAtCaret)
    }

    /** The name that [member] gets when its family takes [newName]. */
    protected open fun nameOf(
        member: PsiElement,
        newName: String,
    ): String {
        return newName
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

/**
 * The name of an overriding member points to the member it overrides: usages and rename of the base reach it. A
 * language with its own way to write a name extends it.
 */
open class LiteOverrideReference(
    element: PsiNameIdentifierOwner,
    private val hierarchy: LiteHierarchy,
) : LiteReference<PsiNameIdentifierOwner>(
    element,
    { element.nameIdentifier },
) {
    /** The override of an override is a use of the member at the top of the chain too. */
    override fun isReferenceTo(element: PsiElement): Boolean {
        return super.isReferenceTo(element) || element in hierarchy.ancestors(this.element)
    }

    override fun resolveTargets(): List<PsiElement> {
        return hierarchy.overridden(element)
    }
}
