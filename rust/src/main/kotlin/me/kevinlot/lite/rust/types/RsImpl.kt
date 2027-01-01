package me.kevinlot.lite.rust.types

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_TYPES
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.selfParameter
import me.kevinlot.lite.rust.psi.traitPath
import me.kevinlot.lite.rust.resolve.ModuleTree
import me.kevinlot.lite.rust.resolve.NameResolver
import me.kevinlot.lite.rust.resolve.RsImplIndex
import me.kevinlot.lite.rust.resolve.RsItemNameIndex

/** `impl<T> Trait for Type<T>` or `impl<T> Type<T>`: what it gives to a type that [self] admits. */
class RsImpl(
    val item: PsiElement,
) {
    companion object {
        private val BLANKETS_KEY = Key.create<CachedValue<List<PsiElement>>>("lite.rs.blankets")
        private val GUARD = RecursionGuard(maxDepth = 16, maxRuns = 1_000)

        /** The [wanted] trait as an `impl<T: Bound> Trait for T` gives it to [type]. */
        fun blanket(
            wanted: RsType.Trait,
            type: RsType,
        ): RsType.Trait? {
            return GUARD.run(
                null,
            ) {
                blankets(wanted.item)
                    .filter { it.self.admits(type) && it.isSatisfied(type) }
                    .mapNotNull { it.traitFor(type) }
                    .firstOrNull(wanted::isSame)
            }
        }

        /** The methods [name] that an `impl<T: Bound> Trait for T` gives to [type]. */
        fun blanketMethods(
            name: String,
            type: RsType,
            place: PsiElement,
        ): List<RsMember> {
            val found = RsItemNameIndex
                .find(place, name)
                .filter { it.isA(E.FUNCTION) && it.selfParameter != null }
                .mapNotNull { it.parent?.parent }
                .filter { it.isA(E.TRAIT_ITEM) }
                .flatMap(::blankets)
                .filter { it.self.admits(type) }
            // the code of a macro can implement the bound: the index does not see it
            return found
                .filter { it.isSatisfied(type) }
                .ifEmpty { found }
                .flatMap { it.methods(name, type) }
        }

        /**
         * The `Item` of [type] when a macro writes its `impl Iterator`, as for the iterators of a slice: an
         * `IntoIterator` beside it has the type as its `IntoIter`, and the two traits have the same `Item`.
         */
        fun itemOf(type: RsType.Adt): RsType? {
            return RsImplIndex
                .implsIn(type.item.containingFile)
                .map(::RsImpl)
                .filter { it.traitName == "IntoIterator" }
                .firstNotNullOfOrNull { it.itemFor(type) }
        }

        private fun blankets(trait: PsiElement): List<RsImpl> {
            val name = (trait as RsNamedElement).name ?: return emptyList()
            return ModuleTree
                .cachedUntilEdit(
                    trait,
                    BLANKETS_KEY,
                ) {
                    RsImplIndex
                        .find(
                            RsImplIndex.blanketKey(name),
                            GlobalSearchScope.allScope(trait.project),
                        )
                        .filter { RsImpl(it).trait == trait }
                }
                .map(::RsImpl)
        }
    }

    /** The type it is for, with its own type parameters. */
    val self: RsType
        get() {
            return RsTypes.writtenIn(item)
        }

    val trait: PsiElement?
        get() {
            return item
                .traitPath
                ?.let { NameResolver.resolvePath(it) }
                ?.firstOrNull { it.isA(E.TRAIT_ITEM) }
        }

    val traitName: String?
        get() {
            return item
                .traitPath
                ?.referenceName
        }

    private val parameters: List<PsiElement>
        get() {
            return RsTypes.parameters(item)
        }

    /** What the associated type [name] is for [type]; null when this `impl` does not write it. */
    fun associated(
        name: String,
        type: RsType,
    ): RsType? {
        return alias(name)?.let { RsTypes.writtenIn(it, bindingsFor(type)) }
    }

    /** What its type parameters are for [type]. */
    fun bindingsFor(type: RsType): TypeBindings<RsType> {
        val found = RsCalls.completed(parameters, self.match(type))
        return RsCalls.closed(parameters, found)
    }

    /** Whether the code shows that [type] has all that the type parameters must have. */
    fun isSatisfied(type: RsType): Boolean {
        val given = bindingsFor(type)
        return parameters.all { parameter ->
            val actual = given[parameter]
            actual == null || !actual.isKnown || RsTypes
                .bounds(parameter, given)
                .all { it !is RsType.Trait || NameResolver.isMarker(it.item) || actual.implemented(it) != null }
        }
    }

    fun methods(
        name: String,
        type: RsType,
    ): List<RsMember> {
        val own = NameResolver.functions(item, name)
        if (own.isNotEmpty()) {
            val given = bindingsFor(type)
            return own.map { RsMember(it, given) }
        }
        val isInTrait = trait?.let { NameResolver.functions(it, name).isNotEmpty() } == true
        if (!isInTrait) return emptyList()
        return traitFor(type)
            ?.methodsFor(name, type)
            .orEmpty()
    }

    /** `Vec<A>` for `Vec<_>`, when the trait of this `impl` must be [bound]: `FromIterator<A>`. */
    fun refined(
        type: RsType,
        bound: RsType.Trait,
    ): RsType? {
        val path = item.traitPath ?: return null
        if (traitName != (bound.item as RsNamedElement).name || !self.admits(type)) return null
        val own = RsTypes.trait(path, TypeBindings()) ?: return null
        val isSame = own
            .bindings
            .types
            .all { (parameter, argument) -> bound.bindings[parameter]?.let(argument::admits) != false }
        if (!isSame) return null
        val found = own
            .bindings
            .types
            .entries
            .fold(
                self.match(type).known(),
            ) { found, (parameter, argument) ->
                val given = bound.bindings[parameter] ?: return@fold found
                argument.match(given) + found
            }
        val completed = RsCalls.completed(parameters, found)
        return self.bind(RsCalls.closed(parameters, completed))
    }

    /** The trait with its arguments and its associated types, for [type]. */
    fun traitFor(type: RsType): RsType.Trait? {
        val path = item.traitPath ?: return null
        val given = bindingsFor(type)
        val written = RsTypes.trait(path, given) ?: return null
        val aliases = NameResolver
            .aliases(item)
            .mapNotNull { alias ->
                written
                    .alias(alias.name.orEmpty())
                    ?.let { it to RsTypes.writtenIn(alias, given) }
            }
            .toMap()
        // `Sub` for `Sub<Rhs = Self>`
        val defaults = RsTypes
            .parameters(written.item)
            .filter { written.bindings[it] == null && it.child(RS_TYPES) != null }
            .associateWith { RsTypes.writtenIn(
                it,
                TypeBindings(mapOf(written.item to type)),
            ) }
        return RsType.Trait(
            written.item,
            written.bindings + TypeBindings(defaults + aliases),
        )
    }

    private fun alias(name: String): PsiElement? {
        return NameResolver
            .aliases(item)
            .firstOrNull { it.name == name }
    }

    /** The `Item` of this `IntoIterator`, when its `IntoIter` is [iterator]. */
    private fun itemFor(iterator: RsType): RsType? {
        val target = alias("IntoIter") ?: return null
        val own = RsTypes.writtenIn(target)
        if (own !is RsType.Adt || !own.admits(iterator)) return null
        return RsTypes.writtenIn(
            alias("Item"),
            RsCalls.closed(parameters, own.match(iterator)),
        )
    }
}

/** Without the parameters whose argument is unknown. */
fun TypeBindings<RsType>.known(): TypeBindings<RsType> {
    return TypeBindings(types.filterValues { it.isKnown })
}
