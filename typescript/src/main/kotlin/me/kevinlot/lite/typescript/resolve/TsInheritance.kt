package me.kevinlot.lite.typescript.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideReference
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.typescript.lexer.TsTokens as T
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsNamedDecl

class TsImplementationSearcher : LiteImplementationSearcher(
    TsInheritance,
)

/** A name in quotes or with a `#` keeps its text. */
class TsOverrideReference(
    element: TsNamedDecl,
) : LiteOverrideReference(
    element,
    TsInheritance,
) {
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        return newName.takeIf { nameToken.isA(T.IDENTIFIER) }
    }
}

class TsOverrideRenameProcessor : LiteOverrideRenameProcessor(
    TsInheritance,
)

/**
 * Supertypes and overrides, both ways, by name: `extends`, `implements`, and an object literal annotated with a type.
 */
object TsInheritance : LiteHierarchy(
    TsLibraryOracle,
) {
    private val MEMBERS = TokenSet.create(
        E.METHOD,
        E.PROPERTY,
        E.PROPERTY_ASSIGNMENT,
    )

    /**
     * The class or variable whose supertype clause or annotation is the type named by [user] (not a type argument of
     * it).
     */
    override fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement> {
        val written = user
            .parent
            ?.takeIf { it.node.elementType == E.TYPE_REFERENCE }
            ?: user
        val position = written.parent as? TsElement ?: return emptyList()
        val inheritor = when (position.type) {
            E.EXTENDS_CLAUSE,
            E.IMPLEMENTS_CLAUSE -> position.parent as? TsClass
            E.TYPE_ANNOTATION -> (position.parent as? TsNamedDecl)?.takeIf {
                it.type == E.VARIABLE && literalOf(it) != null
            }
            else -> null
        }
        return listOfNotNull(inheritor)
    }

    override fun isMember(element: PsiElement): Boolean {
        if (element !is TsNamedDecl || element.name == null) return false
        if (element.type !in MEMBERS && !element.isParameterProperty) return false
        return (element as? TsFunction)?.isConstructor != true && ownerOf(element) != null
    }

    override fun isType(element: PsiElement): Boolean {
        return element is TsClass
    }

    /** In all the parts of an interface: TypeScript merges them. */
    override fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<PsiElement> {
        val bodies = when (type) {
            is TsClass -> TsTypes.merged(type).mapNotNull { it.body }
            is TsNamedDecl -> listOfNotNull(literalOf(type))
            else -> emptyList()
        }
        return bodies
            .flatMap { it.children.toList() }
            .flatMap { listOf(it) + (it as? TsFunction)?.parameters.orEmpty() }
            .filter(::isMember)
    }

    override fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean {
        if (member !is TsNamedDecl || base !is TsNamedDecl) return false
        return !isPrivate(member) && !isPrivate(base) && sameName(member, base)
    }

    /** Class or interface declaring [member], or the variable annotated with a type whose object literal holds it. */
    override fun ownerOf(member: PsiElement): TsNamedDecl? {
        if ((member as? TsNamedDecl)?.isParameterProperty == true) return ownerOf(member.parent.parent)
        val holder = member.parent ?: return null
        if (holder.node?.elementType != E.OBJECT_LITERAL) {
            return (holder.parent as? TsClass)?.takeIf { it.body == holder }
        }
        return (holder.parent as? TsNamedDecl)?.takeIf {
            it.type == E.VARIABLE && it.typeNode != null && literalOf(it) == holder
        }
    }

    override fun supertypes(type: PsiElement): List<PsiElement> {
        val types = when (type) {
            is TsClass -> TsType.Cls(type).supertypes()
            is TsNamedDecl -> listOf(TsTypes.resolve(type.typeNode))
            else -> emptyList()
        }
        return types.mapNotNull { (it as? TsType.Cls)?.decl as? TsClass }
    }

    /** The setter of a getter, and the other overloads. */
    override fun twins(member: PsiElement): List<PsiElement> {
        val owner = ownerOf(member) ?: return emptyList()
        return members(owner, member).filter { it != member && sameName(member, it) }
    }

    private fun isPrivate(member: TsNamedDecl): Boolean {
        return member.hasModifier("private") || member.nameIdentifier?.node?.elementType == T.PRIVATE_NAME
    }

    private fun literalOf(variable: TsNamedDecl): PsiElement? {
        return variable
            .initializer
            ?.takeIf { it.node.elementType == E.OBJECT_LITERAL }
    }

    private fun sameName(
        member: PsiElement,
        other: PsiElement,
    ): Boolean {
        if (member !is TsNamedDecl || other !is TsNamedDecl) return false
        return member.name == other.name && member.isStatic == other.isStatic
    }
}
