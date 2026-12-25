package me.kevinlot.lite.rust.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.search.PsiSearchScopeUtil
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteHierarchy
import me.kevinlot.lite.core.LiteImplementationSearcher
import me.kevinlot.lite.core.LiteOverrideRenameProcessor
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.psi.RsElementTypes as T
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.elementType
import me.kevinlot.lite.rust.psi.isAny
import me.kevinlot.lite.rust.psi.traitPath
import me.kevinlot.lite.rust.types.RsTypes

class RsImplementationSearcher : LiteImplementationSearcher(
    RsInheritance,
)

class RsOverrideRenameProcessor : LiteOverrideRenameProcessor(
    RsInheritance,
)

/** Traits and their impls, both ways: an item of `impl Trait for X` to the trait item, a trait or type to its impls. */
object RsInheritance : LiteHierarchy {
    private val MEMBERS = TokenSet.create(T.CONSTANT, T.FUNCTION, T.TYPE_ALIAS)

    /** Whether [member] is an item of an `impl Trait for X` block (not of an inherent `impl X`). */
    fun implementsTrait(member: PsiElement): Boolean = ownerOf(member)?.let { it.isA(T.IMPL_ITEM) && it.child(T.TRAIT_REF) != null } == true

    /** Impl blocks of a struct, enum or union; impl blocks and sub-traits (`trait B: A`, transitively) of a trait. */
    override fun inheritors(
        type: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        return when (type.elementType) {
            T.ENUM_ITEM,
            T.STRUCT_ITEM -> {
                NameResolver
                    .implsOf(type)
                    .filter { type in RsTypes.typeTargetsOfChild(it) && PsiSearchScopeUtil.isInScope(scope, it) }
            }
            T.TRAIT_ITEM -> traitInheritors(type, scope)
            else -> emptyList()
        }
    }

    override fun isMember(element: PsiElement): Boolean = ownerOf(element)?.let { it.isA(T.TRAIT_ITEM) || implementsTrait(element) } == true

    override fun overridden(member: PsiElement): List<PsiElement> {
        if (!implementsTrait(member)) return emptyList()
        val name = (member as? RsNamedElement)?.name ?: return emptyList()
        val path = ownerOf(member)?.traitPath ?: return emptyList()
        return NameResolver
            .resolvePath(path)
            .filter { it.isA(T.TRAIT_ITEM) }
            .flatMap { NameResolver.traitMembers(it, name) }
            .filter { it.elementType == member.elementType }
    }

    override fun overriders(
        member: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        val trait = ownerOf(member)?.takeIf { it.isA(T.TRAIT_ITEM) } ?: return emptyList()
        val name = (member as? RsNamedElement)?.name ?: return emptyList()
        return direct(trait, scope)
            .filter { it.isA(T.IMPL_ITEM) }
            .flatMap { it.child(T.MEMBERS)?.children.orEmpty().toList() }
            .filter { it.elementType == member.elementType && (it as? RsNamedElement)?.name == name }
    }

    /** The impl blocks and sub-traits that name [trait] themselves. */
    private fun direct(
        trait: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> = LiteHierarchy.users(trait, scope).mapNotNull(::inheritorAt).distinct()

    /** The `impl Trait for X` or `trait B: Trait` whose trait position holds [ref] (not a type argument, not a bound of a parameter). */
    private fun inheritorAt(ref: PsiElement): PsiElement? {
        val owner = ref
            .parent
            ?.takeIf { it.isA(T.TRAIT_REF) }
            ?.parent
            ?: return null
        if (owner.isA(T.IMPL_ITEM)) return owner
        return owner
            .takeIf { it.isA(T.BOUND) }
            ?.parent
            ?.parent
            ?.takeIf { it.isA(T.TYPE_PARAM_BOUNDS) }
            ?.parent
            ?.takeIf { it.isA(T.TRAIT_ITEM) }
    }

    /** The trait or impl block whose body declares [member]. */
    private fun ownerOf(member: PsiElement): PsiElement? {
        if (member !is RsNamedElement || !member.isAny(MEMBERS)) return null
        return member
            .parent
            ?.takeIf { it.isA(T.MEMBERS) }
            ?.parent
            ?.takeIf { it.isA(T.TRAIT_ITEM) || it.isA(T.IMPL_ITEM) }
    }

    private fun subTraits(
        item: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> = if (item.isA(T.TRAIT_ITEM)) direct(item, scope).filter { it.isA(T.TRAIT_ITEM) } else emptyList()

    private fun traitInheritors(
        trait: PsiElement,
        scope: SearchScope,
    ): List<PsiElement> {
        return LiteHierarchy
            .reachable(trait) { next -> if (next == trait) direct(trait, scope) else subTraits(next, scope) }
            .filter { it != trait }
    }
}
