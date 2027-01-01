package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.search.PsiSearchScopeUtil
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.isAny
import me.kevinlot.lite.rust.psi.traitPath

class RsImplementationSearcher : LiteImplementationSearcher(
    RsInheritance,
)

class RsOverrideRenameProcessor : LiteOverrideRenameProcessor(
    RsInheritance,
)

/** Traits and their impls, both ways: an item of `impl Trait for X` to the trait item, a trait or type to its impls. */
object RsInheritance : LiteHierarchy(
    RsLibraryOracle,
) {
    private val MEMBERS = TokenSet.create(E.CONSTANT, E.FUNCTION, E.TYPE_ALIAS)

    override fun direct(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        if (type.isA(E.TRAIT_ITEM)) return super.direct(type, scope)
        return NameResolver
            .implsOf(type)
            .filter { type in NameResolver.typeTargets(it) && PsiSearchScopeUtil.isInScope(scope, it) }
    }

    /** Whether [member] is an item of an `impl Trait for X` block (not of an inherent `impl X`). */
    fun implementsTrait(member: PsiElement): Boolean {
        return ownerOf(member)?.let { it.isA(E.IMPL_ITEM) && it.child(E.TRAIT_REF) != null } == true
    }

    /** Impl blocks of a struct, enum or union; impl blocks and sub-traits (`trait B: A`, transitively) of a trait. */
    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        val all = super.inheritors(type, scope)
        if (!type.isA(E.TRAIT_ITEM)) return all
        // an `impl` of a sub-trait is not one of the trait: the same type has its own `impl` of the trait
        return all.filter { it != type && (it.isA(E.TRAIT_ITEM) || type in supertypes(it)) }
    }

    /**
     * The `impl Trait for X` or `trait B: Trait` whose trait position holds [user] (not a type argument, not a bound of
     * a parameter).
     */
    override fun inheritorsAt(
        user: PsiElement,
        type: PsiElement,
    ): List<PsiElement> {
        val owner = user
            .parent
            ?.takeIf { it.isA(E.TRAIT_REF) }
            ?.parent
            ?: return emptyList()
        if (owner.isA(E.IMPL_ITEM)) return listOf(owner)
        val bounded = owner
            .takeIf { it.isA(E.BOUND) }
            ?.parent
            ?.parent
            ?.takeIf { it.isA(E.TYPE_PARAM_BOUNDS) }
            ?.parent
        return listOfNotNull(bounded).filter { it.isA(E.TRAIT_ITEM) }
    }

    override fun isMember(element: PsiElement): Boolean {
        return ownerOf(element)?.isA(E.TRAIT_ITEM) == true || implementsTrait(element)
    }

    override fun isType(element: PsiElement): Boolean {
        return element.isA(E.TRAIT_ITEM) || element.isA(E.ENUM_ITEM) || element.isA(E.STRUCT_ITEM)
    }

    override fun members(
        type: PsiElement,
        member: PsiElement,
    ): List<PsiElement> {
        val name = (member as? RsNamedElement)?.name ?: return emptyList()
        return NameResolver.traitMembers(type, name)
    }

    /** [members] gives only the same name. An `impl` has the items of its own trait, not of a supertrait. */
    override fun overrides(
        member: PsiElement,
        base: PsiElement,
    ): Boolean {
        return member.elementType == base.elementType
            && ownerOf(member)?.let { ownerOf(base) in supertypes(it) } == true
    }

    /** The trait or impl block whose body declares [member]. */
    override fun ownerOf(member: PsiElement): PsiElement? {
        if (member !is RsNamedElement || !member.isAny(MEMBERS)) return null
        return member
            .parent
            ?.takeIf { it.isA(E.MEMBERS) }
            ?.parent
            ?.takeIf { it.isA(E.TRAIT_ITEM) || it.isA(E.IMPL_ITEM) }
    }

    /** The trait of an `impl`. A sub-trait overrides nothing. */
    override fun supertypes(type: PsiElement): List<PsiElement> {
        if (!type.isA(E.IMPL_ITEM)) return emptyList()
        return type
            .traitPath
            ?.let { NameResolver.resolvePath(it) }
            .orEmpty()
            .filter { it.isA(E.TRAIT_ITEM) }
    }
}
