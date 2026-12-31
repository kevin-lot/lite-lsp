package me.kevinlot.lite.typescript.resolve

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.LiteCache
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.LiteReference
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

/** The name of an overriding member points to the member it overrides: usages and rename of the base reach it. */
class TsOverrideReference(
    element: TsNamedDecl,
) : LiteReference<TsNamedDecl>(
    element,
    { element.nameIdentifier },
) {
    /** The override of an override is a use of the member at the top of the chain too. */
    override fun isReferenceTo(element: PsiElement): Boolean {
        return super.isReferenceTo(element) || element in TsInheritance.ancestors(this.element)
    }

    override fun resolveTargets(): List<PsiElement> {
        return TsInheritance.overridden(element)
    }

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
object TsInheritance : LiteHierarchy {
    private val MEMBERS = TokenSet.create(
        E.METHOD,
        E.PROPERTY,
        E.PROPERTY_ASSIGNMENT,
    )
    private val OVERRIDDEN = Key.create<CachedValue<List<PsiElement>>>("lite.ts.overridden")

    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<TsNamedDecl> {
        if (type !is TsClass) return emptyList()
        return LiteHierarchy
            .reachable<TsNamedDecl>(
                type,
            ) { next -> if (next is TsClass) direct(next, scope) else emptyList() }
            .toList()
    }

    override fun isMember(element: PsiElement): Boolean {
        if (element !is TsNamedDecl || element.type !in MEMBERS || element.name == null) return false
        if (element.hasModifier("private") || element.nameIdentifier?.node?.elementType == T.PRIVATE_NAME) return false
        return (element as? TsFunction)?.isConstructor != true && ownerOf(element) != null
    }

    override fun overridden(member: PsiElement): List<PsiElement> {
        if (member !is TsNamedDecl || !isMember(member)) return emptyList()
        return LiteCache.cached(
            member,
            OVERRIDDEN,
            TsLibraryOracle,
        ) {
            ownerOf(member)
                ?.let { owner -> LiteHierarchy.nearest(
                    owner,
                    ::supertypes,
                ) { type -> members(type).filter { matches(it, member) } } }
                .orEmpty()
        }
    }

    override fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<TsNamedDecl> {
        if (member !is TsNamedDecl || !isMember(member)) return emptyList()
        val owner = ownerOf(member) ?: return emptyList()
        return inheritors(owner, scope)
            .flatMap(::members)
            .filter { matches(it, member) }
    }

    private fun direct(
        type: TsClass,
        scope: SearchScope,
    ): List<TsNamedDecl> {
        return LiteHierarchy
            .users(type, scope)
            .mapNotNull(::inheritorAt)
    }

    /**
     * The class or variable whose supertype clause or annotation is the type named by [ref] (not a type argument of
     * it).
     */
    private fun inheritorAt(ref: PsiElement): TsNamedDecl? {
        val type = ref
            .parent
            ?.takeIf { it.node.elementType == E.TYPE_REFERENCE }
            ?: ref
        val position = type.parent as? TsElement ?: return null
        return when (position.type) {
            E.EXTENDS_CLAUSE,
            E.IMPLEMENTS_CLAUSE -> position.parent as? TsClass
            E.TYPE_ANNOTATION -> (position.parent as? TsNamedDecl)?.takeIf {
                it.type == E.VARIABLE && literalOf(it) != null
            }
            else -> null
        }
    }

    private fun literalOf(variable: TsNamedDecl): PsiElement? {
        return variable
            .initializer
            ?.takeIf { it.node.elementType == E.OBJECT_LITERAL }
    }

    private fun matches(
        candidate: TsNamedDecl,
        member: TsNamedDecl,
    ): Boolean {
        return candidate.name == member.name && candidate.isStatic == member.isStatic
    }

    private fun members(owner: TsNamedDecl): List<TsNamedDecl> {
        val holder = (owner as? TsClass)?.body ?: literalOf(owner)
        return holder
            ?.children
            .orEmpty()
            .filterIsInstance<TsNamedDecl>()
            .filter(::isMember)
    }

    /** Class or interface declaring [member], or the variable annotated with a type whose object literal holds it. */
    private fun ownerOf(member: TsNamedDecl): TsNamedDecl? {
        val holder = member.parent ?: return null
        if (holder.node.elementType != E.OBJECT_LITERAL) {
            return (holder.parent as? TsClass)?.takeIf { it.body == holder }
        }
        return (holder.parent as? TsNamedDecl)?.takeIf {
            it.type == E.VARIABLE && it.typeNode != null && literalOf(it) == holder
        }
    }

    private fun supertypes(owner: TsNamedDecl): List<TsClass> {
        val types = when (owner) {
            is TsClass -> {
                (
                    TsTypes.supertypes(TsTy.Inst(owner))
                    + owner.child(E.IMPLEMENTS_CLAUSE)?.children.orEmpty().map { TsTypes.tyOf(it, emptyMap()) }
                )
            }
            else -> listOfNotNull(owner.typeNode?.let { TsTypes.tyOf(it, emptyMap()) })
        }
        return types.mapNotNull { (it as? TsTy.Inst)?.decl as? TsClass }
    }
}
