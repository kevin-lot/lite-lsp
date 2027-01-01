package me.kevinlot.lite.scala

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveResult
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideReference
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.scala.ScalaElementTypes as E

class ScalaImplementationSearcher : LiteImplementationSearcher(
    ScalaInheritance,
)

/** Its resolution can need the name itself, as for each [ScalaReference]. */
class ScalaOverrideReference(
    element: ScalaNamed,
) : LiteOverrideReference(
    element,
    ScalaInheritance,
) {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return ScalaReference.resolve(this)
    }
}

/** The setter of `size` is `size_=`. */
class ScalaOverrideRenameProcessor : LiteOverrideRenameProcessor(
    ScalaInheritance,
) {
    override fun nameOf(
        member: PsiElement,
        newName: String,
    ): String {
        val getter = unquoted(newName).removeSuffix(ScalaInheritance.SETTER)
        val name = if (ScalaInheritance.isSetter(member)) getter + ScalaInheritance.SETTER else getter
        return if (newName.startsWith('`')) "`$name`" else name
    }
}

/**
 * Supertypes and overrides, both ways: a member to what it overrides or implements, a type or member to its
 * implementations.
 */
object ScalaInheritance : LiteHierarchy() {
    /** The end of the name of a setter. */
    const val SETTER = "_="

    /** The class, object, enum case or `new T { … }` whose parents name [user] (not as a type argument of one). */
    override fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement> {
        val list = user
            .takeIf { it is ScalaType }
            ?.parent
            ?: return emptyList()
        val inheritor = if (list.isA(E.EXTENDS)) {
            list
                .parent
                ?.takeIf { it is ScalaClass || it is ScalaEnumCase }
        } else {
            list.takeIf { it.isA(E.NEW) && it.children.any { child -> child.isA(E.TEMPLATE_BODY) } }
        }
        return listOfNotNull(inheritor)
    }

    override fun isMember(element: PsiElement): Boolean {
        return element is ScalaNamed && element.name != null && ownerOf(element) != null
    }

    /** Whether [element] runs for `a.size = 2`. */
    fun isSetter(element: PsiElement): Boolean {
        return element is ScalaFunction && element.name?.endsWith(SETTER) == true
    }

    override fun isType(element: PsiElement): Boolean {
        return element is ScalaClass && !element.isObject
    }

    /** Whether [member] is declared in a type that writes supertypes: decided on the tree, without resolving. */
    fun mayOverride(member: ScalaNamed): Boolean {
        return member.name != null && ownerOf(member)?.let(::superTypes).orEmpty().isNotEmpty()
    }

    override fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<PsiElement> {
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
    override fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean {
        if (member !is ScalaNamed || base !is ScalaNamed || base == member || base.isPrivate) return false
        if (member.name == null || base.name != member.name) return false
        return when (base) {
            is ScalaFunction -> arity(member) == base.arity
            is ScalaTypeAlias -> member is ScalaTypeAlias
            else -> member is ScalaVariable
        }
    }

    /** The class, enum case or `new T { … }` whose body or parameters declare [member]. */
    override fun ownerOf(member: PsiElement): PsiElement? {
        return when (member) {
            is ScalaFunction,
            is ScalaTypeAlias -> templateOf(member.parent)
            is ScalaVariable -> ownerOfVariable(member)
            else -> null
        }
    }

    /** The last parent is the nearest one. */
    override fun supertypes(type: PsiElement): List<PsiElement> {
        return superTypes(type)
            .asReversed()
            .mapNotNull(ScalaResolve::classOfType)
    }

    /** The setter `size_=` of a getter `size`, and its getter. */
    override fun twins(member: PsiElement): List<PsiElement> {
        val owner = ownerOf(member) ?: return emptyList()
        val name = (member as? ScalaNamed)
            ?.name
            ?.removeSuffix(SETTER)
            ?: return emptyList()
        return members(owner, member)
            .filterIsInstance<ScalaNamed>()
            .filter { it.name?.removeSuffix(SETTER) == name && isSetter(it) != isSetter(member) }
            .filter { listOf(it, member).any { each -> !isSetter(each) && arity(each) == 0 } }
    }

    private fun arity(member: PsiElement): Int? {
        return when (member) {
            is ScalaFunction -> member.arity
            is ScalaVariable -> 0
            else -> null
        }
    }

    private fun ownerOfVariable(variable: ScalaVariable): PsiElement? {
        val binder = variable.binder
        if (variable.isParam) return binder.takeIf { variable.isFieldParam }
        return binder
            ?.takeIf { it.isA(E.VAL_DECL) }
            ?.let { templateOf(it.parent) }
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
