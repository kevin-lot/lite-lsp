package me.kevinlot.lite.core

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.util.Processor

/** Supertypes and overrides of one language, both ways. Every function answers "none" for what is not its language's. */
interface LiteHierarchy {
    /** Types that extend or implement [type], directly or not. */
    fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement>

    /** Whether [element] is a member this language declares in a type: the ones a rename follows through the overrides. */
    fun isMember(element: PsiElement): Boolean

    /** Nearest members of the supertypes that [member] overrides or implements. */
    fun overridden(member: PsiElement): List<PsiElement>

    /** Members of the [inheritors] of the owner of [member] that override or implement it. */
    fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<PsiElement>

    /** The declaration at the top of the override chain of [member], or [member] itself. */
    fun root(member: PsiElement): PsiElement {
        val seen = HashSet<PsiElement>()
        return generateSequence(member) { current -> overridden(current).firstOrNull { it.isWritable && seen.add(it) } }.last()
    }
}

/** Go to Implementation: the subtypes of a type, the overrides of a member. */
abstract class LiteImplementationSearcher(
    private val hierarchy: LiteHierarchy,
) : QueryExecutorBase<PsiElement, DefinitionsScopedSearch.SearchParameters>(true) {
    override fun processQuery(
        parameters: DefinitionsScopedSearch.SearchParameters,
        consumer: Processor<in PsiElement>,
    ) {
        val element = parameters.element
        (hierarchy.inheritors(element, parameters.scope) + hierarchy.overriders(element, parameters.scope)).all(consumer::process)
    }
}

/** Renaming a member renames its whole override chain, from the declaration at its top. */
abstract class LiteOverrideRenameProcessor(
    private val hierarchy: LiteHierarchy,
) : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean = hierarchy.isMember(element)

    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
    ) {
        hierarchy.overriders(element, element.useScope).forEach { allRenames[it] = newName }
    }

    override fun substituteElementToRename(
        element: PsiElement,
        editor: Editor?,
    ): PsiElement = hierarchy.root(element)
}
