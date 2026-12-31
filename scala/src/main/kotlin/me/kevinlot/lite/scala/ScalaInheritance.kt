package me.kevinlot.lite.scala

import com.intellij.psi.PsiElement
import com.intellij.psi.search.SearchScope
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.scala.ScalaElementTypes as E

class ScalaImplementationSearcher : LiteImplementationSearcher(
    ScalaInheritance,
)

/** The name of a member points to the member it overrides or implements: usages and rename of the base reach it. */
class ScalaOverrideReference(
    element: ScalaNamed,
) : ScalaReference<ScalaNamed>(
    element,
    { element.nameIdentifier },
) {
    /** The override of an override is a use of the member at the top of the chain too. */
    override fun isReferenceTo(element: PsiElement): Boolean {
        return super.isReferenceTo(element) || element in ScalaInheritance.ancestors(this.element)
    }

    override fun resolveTargets(): List<PsiElement> {
        return ScalaInheritance.overridden(element)
    }
}

class ScalaOverrideRenameProcessor : LiteOverrideRenameProcessor(
    ScalaInheritance,
)

/**
 * Supertypes and overrides, both ways: a member to what it overrides or implements, a type or member to its
 * implementations.
 */
object ScalaInheritance : LiteHierarchy {
    /** Classes, traits, objects, enums, enum cases and anonymous classes that name [type] as a parent. */
    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        return LiteHierarchy
            .reachable(
                type,
            ) { next -> extensible(next)?.let { LiteHierarchy.users(it, scope).mapNotNull(::inheritorAt) }.orEmpty() }
            .toList()
    }

    override fun isMember(element: PsiElement): Boolean {
        return element is ScalaNamed && element.name != null && ownerOf(element) != null
    }

    /** Whether [member] is declared in a type that writes supertypes: decided on the tree, without resolving. */
    fun mayOverride(member: ScalaNamed): Boolean {
        return member.name != null && ownerOf(member)?.let(::superTypes).orEmpty().isNotEmpty()
    }

    override fun overridden(member: PsiElement): List<PsiElement> {
        if (member !is ScalaNamed) return emptyList()
        val owner = ownerOf(member) ?: return emptyList()
        return LiteHierarchy.nearest(
            owner,
            ::parents,
        ) { type -> members(type).filter { overrides(member, it) } }
    }

    override fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        if (member !is ScalaNamed) return emptyList()
        val owner = ownerOf(member) ?: return emptyList()
        return inheritors(owner, scope)
            .flatMap(::members)
            .filter { overrides(it, member) }
    }

    /** The class, enum case or `new T { … }` whose body or parameters declare [member]. */
    fun ownerOf(member: PsiElement): PsiElement? {
        return when (member) {
            is ScalaFunction,
            is ScalaTypeAlias -> templateOf(member.parent)
            is ScalaVariable -> ownerOfVariable(member)
            else -> null
        }
    }

    private fun arity(member: ScalaNamed): Int? {
        return when (member) {
            is ScalaFunction -> member.arity
            is ScalaVariable -> 0
            else -> null
        }
    }

    private fun extensible(type: PsiElement): ScalaClass? {
        return (type as? ScalaClass)?.takeIf { !it.isObject }
    }

    /** The type whose parents name [ref] (not as a type argument of one). */
    private fun inheritorAt(ref: PsiElement): PsiElement? {
        val list = ref
            .takeIf { it is ScalaType }
            ?.parent
            ?: return null
        if (list.isA(E.EXTENDS)) return list.parent?.takeIf { it is ScalaClass || it is ScalaEnumCase }
        return list.takeIf { it.isA(E.NEW) && it.children.any { child -> child.isA(E.TEMPLATE_BODY) } }
    }

    private fun members(type: PsiElement): List<ScalaNamed> {
        return when (type) {
            is ScalaClass -> type.members
            is ScalaEnumCase -> type.params
            else -> type.children.filter { it.isA(E.TEMPLATE_BODY) }.flatMap(ScalaScopes::declarations)
        }.filter { ownerOf(it) == type }
    }

    /**
     * `override` is optional when implementing: same name, same parameter count; a `val` may implement a parameterless
     * `def`.
     */
    private fun overrides(
        member: ScalaNamed,
        base: ScalaNamed,
    ): Boolean {
        if (base == member || base.isPrivate || member.name == null || base.name != member.name) return false
        return when (base) {
            is ScalaFunction -> arity(member) == base.arity
            is ScalaTypeAlias -> member is ScalaTypeAlias
            else -> member is ScalaVariable
        }
    }

    private fun ownerOfVariable(variable: ScalaVariable): PsiElement? {
        val binder = variable.binder
        if (variable.isParam) return binder.takeIf { variable.isFieldParam }
        return binder
            ?.takeIf { it.isA(E.VAL_DECL) }
            ?.let { templateOf(it.parent) }
    }

    /** The last parent is the nearest one. */
    private fun parents(owner: PsiElement): List<PsiElement> {
        return superTypes(owner)
            .asReversed()
            .mapNotNull(ScalaResolve::classOfType)
    }

    private fun superTypes(owner: PsiElement): List<ScalaType> {
        return when {
            owner is ScalaClass -> owner.superTypes
            owner is ScalaEnumCase -> owner.superTypes
            owner.isA(E.NEW) -> owner.children.filterIsInstance<ScalaType>()
            else -> emptyList()
        }
    }

    private fun templateOf(body: PsiElement?): PsiElement? {
        return body
            ?.takeIf { it.isA(E.TEMPLATE_BODY) }
            ?.parent
            ?.takeIf { it is ScalaClass || it.isA(E.NEW) }
    }
}
