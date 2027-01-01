package me.kevinlot.lite.rust.types

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import java.util.concurrent.ConcurrentHashMap
import me.kevinlot.lite.core.LiteType
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.cargo.CargoProjects
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.resolve.ModuleTree
import me.kevinlot.lite.rust.resolve.NameResolver
import me.kevinlot.lite.rust.resolve.Ns
import me.kevinlot.lite.rust.resolve.RsImplIndex

/**
 * Just enough types to find the fields and the methods of an expression. A type has traits, and a trait gives a value
 * to its parameters and to its associated types: `Item` of `Iterator` is a parameter like another one.
 */
sealed class RsType : LiteType<RsType> {
    companion object {
        private const val MAX_DEREF = 6

        private val ASSOCIATED_KEY = Key.create<CachedValue<ConcurrentHashMap<Question, RsType>>>("lite.rs.associated")
        private val GUARD = RecursionGuard(maxDepth = 48, maxRuns = 5_000)
        private val TRAITS_KEY = Key.create<CachedValue<ConcurrentHashMap<Question, TraitAnswer>>>("lite.rs.traits")
        private val VISITS = RecursionGuard(maxRuns = 2_000)

        /** [type], or unknown when it is too large. */
        fun limited(type: RsType): RsType {
            return if (type.size > LiteType.MAX_SIZE) Unknown else type
        }
    }

    override val bindings: TypeBindings<RsType> = TypeBindings()
    override val declaration: PsiElement? = null
    override val size: Long = 1

    /** This type, then what each `*` gives: where Rust looks for a member. With a lock, two threads could block. */
    val derefs: List<RsType> by lazy(
        LazyThreadSafetyMode.PUBLICATION,
    ) {
        val found = mutableListOf<RsType>()
        var next: RsType? = this
        while (next != null && found.size < MAX_DEREF && next !in found) {
            found += next
            next = next.dereferenced()
        }
        found
    }

    /** Whether no part of this type is unknown. */
    open val isComplete: Boolean = true

    open val isKnown: Boolean = true

    /** Whether a value of the type [actual] can have this type, the one of an `impl`: each parameter takes all. */
    open fun admits(actual: RsType): Boolean {
        return this == actual || !actual.isKnown
    }

    /** `Target` of `impl Deref for X { type Target = A; }`, by the name of the [trait]; null when no code gives it. */
    open fun associated(
        trait: String,
        name: String,
    ): RsType? {
        val given = implemented { (it as RsNamedElement).name == trait } ?: return null
        return given.value(name) ?: given.alias(name)?.takeIf { this is Param }?.let(::Param)
    }

    /** The same type, with what [given] has in the place of its type parameters. */
    open fun bind(given: TypeBindings<RsType>): RsType {
        return this
    }

    /** This type, with what [other], the type of the same value, tells of its unknown parts. */
    open fun completedBy(other: RsType): RsType {
        return this
    }

    /** What `*` gives. */
    open fun dereferenced(): RsType? {
        return associated("Deref", "Target")
    }

    override fun elementType(): RsType? {
        return associated("IntoIterator", "Item") ?: associated("Iterator", "Item")
    }

    open fun field(name: String): RsMember? {
        return null
    }

    /** This type as a function, when the code can call its values. */
    open fun function(): Function? {
        return null
    }

    /** The [wanted] trait as this type has it, with its associated types; null when it does not have it. */
    open fun implemented(wanted: Trait): Trait? {
        return implemented { it == wanted.item } ?: RsImpl.blanket(wanted, this)
    }

    /** The `impl` blocks for this type that [place] sees. */
    open fun impls(place: PsiElement): List<RsImpl> {
        return emptyList()
    }

    override fun match(actual: RsType): TypeBindings<RsType> {
        return TypeBindings()
    }

    /** The methods [name] of this type itself, without the ones of what it points to. */
    open fun methods(
        name: String,
        place: PsiElement,
    ): List<RsMember> {
        val traits = TypeHierarchy(this)
            .types
            .filterIsInstance<Trait>()
        val found = traits.filter { NameResolver.functions(it.item, name).isNotEmpty() }
        // a trait hides the function of its supertrait
        val hidden = found.flatMap { type ->
            TypeHierarchy<RsType>(type)
                .types
                .drop(1)
                .mapNotNull { it.declaration }
        }
        return found
            .filter { it.item !in hidden }
            .ifEmpty { found.take(1) }
            .flatMap { type -> NameResolver.functions(type.item, name).map { RsMember(it, selfBindings(traits)) } }
    }

    /** What [pick] gives for this type, else for what it points to. To look for `Target` asks for the type itself. */
    fun <T : Any> nearest(pick: (RsType) -> T?): T? {
        return pick(this) ?: derefs.firstNotNullOfOrNull(pick)
    }

    override fun supertypes(): List<RsType> {
        return emptyList()
    }

    /** What the `impl` blocks of [impls] give for the associated type [name] of [trait]. */
    protected fun implAssociated(
        impls: List<RsImpl>,
        trait: String,
        name: String,
    ): RsType? {
        return GUARD.run(
            null,
        ) { impls.filter { it.traitName == trait }.firstNotNullOfOrNull { it.associated(name, this) } }
    }

    /** The methods [name] that the `impl` blocks give, the ones of the type before the ones of its traits. */
    protected fun implMethods(
        name: String,
        place: PsiElement,
    ): List<RsMember> {
        val (traits, own) = impls(place).partition { it.traitName != null }
        return own
            .flatMap { it.methods(name, this) }
            .ifEmpty { traits.flatMap { it.methods(name, this) } }
    }

    /** The [wanted] trait as the `impl` blocks of [impls], or an `impl` for all the types, give it. */
    protected fun implTrait(
        impls: List<RsImpl>,
        wanted: Trait,
    ): Trait? {
        return GUARD.run(
            null,
        ) {
            // `SliceIndex<str>` and `SliceIndex<[A]>` are two traits of a range
            val found = impls
                .filter { it.traitName == (wanted.item as RsNamedElement).name && it.trait == wanted.item }
                .filter { it.traitFor(this)?.let(wanted::isSame) == true }
            val best = found
                .singleOrNull()
                ?: found.firstOrNull { it.isSatisfied(this) }
                ?: found.firstOrNull()
            best?.traitFor(this) ?: RsImpl.blanket(wanted, this)
        }
    }

    private fun implemented(isWanted: (PsiElement) -> Boolean): Trait? {
        return VISITS.run(
            null,
        ) {
            val hierarchy = TypeHierarchy(this)
            hierarchy
                .types
                .filterIsInstance<Trait>()
                .firstOrNull { isWanted(it.item) }
                // a subtrait can give the types: `DoubleEndedIterator<Item = A>`
                ?.let { Trait(it.item, hierarchy.bindings) }
        }
    }

    private fun selfBindings(traits: List<Trait>): TypeBindings<RsType> {
        val given = TypeHierarchy(this).bindings
        return given + TypeBindings(traits.associate { it.item to this })
    }

    /** A struct, an enum or a union, with its arguments. */
    data class Adt(
        val item: RsNamedElement,
        val arguments: List<RsType>,
    ) : RsType() {
        override val bindings: TypeBindings<RsType> by lazy(
            LazyThreadSafetyMode.PUBLICATION,
        ) { TypeBindings.of(RsTypes.parameters(item), arguments) }
        override val declaration: PsiElement = item
        override val isComplete = arguments.all { it.isComplete }
        override val size = 1 + arguments.sumOf { it.size }

        private val hash = 31 * item.hashCode() + arguments.hashCode()

        override fun admits(actual: RsType): Boolean {
            if (actual !is Adt) return !actual.isKnown
            return item == actual.item && arguments
                .zip(actual.arguments)
                .all { (own, other) -> own.admits(other) }
        }

        override fun associated(
            trait: String,
            name: String,
        ): RsType? {
            val answers = ModuleTree.cachedUntilEdit(
                item,
                ASSOCIATED_KEY,
            ) { ConcurrentHashMap() }
            val question = Question(this, trait, name)
            answers[question]?.let { return it.takeIf(RsType::isKnown) }
            val answer = implAssociated(impls(item), trait, name)
                ?: takeIf { trait == "Iterator" && name == "Item" }?.let(RsImpl::itemOf)
            answers[question] = answer ?: Unknown
            return answer?.takeIf { it.isKnown }
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(copy(
                arguments = arguments.map { it.bind(given) },
            ))
        }

        override fun completedBy(other: RsType): RsType {
            if (isComplete || other !is Adt || item != other.item) return this
            return copy(arguments = completed(
                arguments,
                other.arguments,
            ))
        }

        override fun equals(other: Any?): Boolean {
            return this === other
                || (other is Adt && hash == other.hash && item == other.item && arguments == other.arguments)
        }

        override fun field(name: String): RsMember? {
            return NameResolver
                .fieldsOf(item)
                .firstOrNull { NameResolver.fieldName(it) == name }
                ?.let { RsMember(it, bindings) }
        }

        /** To look for a type in a map reads all of it: a long chain of iterators would read each one again. */
        override fun hashCode(): Int {
            return hash
        }

        override fun implemented(wanted: Trait): Trait? {
            val answers = ModuleTree.cachedUntilEdit(item, TRAITS_KEY) { ConcurrentHashMap() }
            val question = Question(this, wanted, "")
            answers[question]?.let { return it.trait }
            val answer = implTrait(impls(item), wanted)
                ?: Trait(wanted.item, TypeBindings()).takeIf { wanted.item in NameResolver.derivedTraits(item) }
                ?: iterator(wanted.item)
            answers[question] = TraitAnswer(answer)
            return answer
        }

        override fun impls(place: PsiElement): List<RsImpl> {
            return NameResolver
                .implsOf(item)
                .map(::RsImpl)
                .filter { it.self.admits(this) }
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            val other = actual.nearest { type -> (type as? Adt)?.takeIf { it.item == item } } ?: return TypeBindings()
            return matchAll(arguments, other.arguments)
        }

        override fun methods(
            name: String,
            place: PsiElement,
        ): List<RsMember> {
            val found = implMethods(name, place) + NameResolver
                .derivedTraits(item)
                .flatMap { trait -> Trait(trait, TypeBindings()).methodsFor(name, this) }
            return found.ifEmpty {
                NameResolver
                    .lexical("Iterator", setOf(Ns.TYPES), item)
                    .firstOrNull { it.isA(E.TRAIT_ITEM) }
                    ?.let(::iterator)
                    ?.methodsFor(name, this)
                    .orEmpty()
            }
        }

        override fun supertypes(): List<RsType> {
            return impls(item).mapNotNull { it.traitFor(this) }
        }

        /** [trait], when it is the `Iterator` that a macro gives to this type. */
        private fun iterator(trait: PsiElement): Trait? {
            if ((trait as RsNamedElement).name != "Iterator") return null
            val alias = Trait(trait, TypeBindings()).alias("Item") ?: return null
            val item = RsImpl.itemOf(this) ?: return null
            return Trait(
                trait,
                TypeBindings(mapOf(alias to item)),
            )
        }
    }

    /** A function, a closure, or a bound `Fn(A) -> B`. */
    data class Function(
        val parameters: List<RsType>,
        val result: RsType,
    ) : RsType() {
        override val isComplete = result.isComplete && parameters.all { it.isComplete }
        override val size = 1 + result.size + parameters.sumOf { it.size }

        override fun admits(actual: RsType): Boolean {
            return actual is Function || !actual.isKnown
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Function(
                parameters.map { it.bind(given) },
                result.bind(given),
            ))
        }

        override fun function(): Function {
            return this
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            val other = actual.nearest { it.function() } ?: return TypeBindings()
            // `map(Some)`: what the function gets tells the `T` of what it gives
            val given = matchAll(other.parameters, parameters)
            return matchAll(parameters, other.parameters) + result.match(other.result.bind(given))
        }
    }

    /** What an `async` function or block gives, until `.await` reads its [output]. */
    data class Future(
        val output: RsType,
    ) : RsType() {
        override val isComplete = output.isComplete
        override val size = 1 + output.size

        override fun associated(
            trait: String,
            name: String,
        ): RsType? {
            return output.takeIf { name == "Output" && (trait == "Future" || trait == "IntoFuture") }
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Future(output.bind(given)))
        }

        override fun completedBy(other: RsType): RsType {
            return if (other is Future) Future(output.completedBy(other.output)) else this
        }
    }

    /** A type that the code around chooses: `T`, `Self` of a trait, or the associated type of an unknown type. */
    data class Param(
        val parameter: PsiElement,
    ) : RsType() {
        override fun admits(actual: RsType): Boolean {
            return true
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return given[parameter] ?: this
        }

        override fun function(): Function? {
            return supertypes().firstNotNullOfOrNull { it as? Function }
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            if (!actual.isKnown) return TypeBindings()
            return TypeBindings(mapOf(parameter to actual))
        }

        override fun supertypes(): List<RsType> {
            if (parameter.isA(E.TRAIT_ITEM)) return listOf(Trait(parameter, TypeBindings()))
            return RsTypes.bounds(parameter)
        }
    }

    data class Prim(
        val name: String,
    ) : RsType() {
        override fun implemented(wanted: Trait): Trait? {
            return implTrait(impls(wanted.item), wanted)
        }

        override fun impls(place: PsiElement): List<RsImpl> {
            return named(name, this, place)
        }

        override fun methods(
            name: String,
            place: PsiElement,
        ): List<RsMember> {
            return implMethods(name, place)
        }
    }

    /** `&A`, `&mut A` or `*const A`. */
    data class Ref(
        val inner: RsType,
    ) : RsType() {
        override val isComplete = inner.isComplete
        override val isKnown = inner.isKnown
        override val size = 1 + inner.size

        override fun admits(actual: RsType): Boolean {
            return if (actual is Ref) inner.admits(actual.inner) else !actual.isKnown
        }

        override fun associated(
            trait: String,
            name: String,
        ): RsType? {
            val item = inner
                .declaration
                ?.takeIf { inner is Adt }
                ?: return null
            return implAssociated(impls(item), trait, name)?.takeIf { it.isKnown }
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Ref(inner.bind(given)))
        }

        override fun completedBy(other: RsType): RsType {
            return if (other is Ref) Ref(inner.completedBy(other.inner)) else this
        }

        override fun dereferenced(): RsType {
            return inner
        }

        override fun elementType(): RsType? {
            if (inner is Slice) return Ref(inner.element)
            // `for a in &mut iterator`
            return super.elementType() ?: inner.associated("Iterator", "Item")
        }

        override fun implemented(wanted: Trait): Trait? {
            return implTrait(impls(wanted.item), wanted)
        }

        override fun impls(place: PsiElement): List<RsImpl> {
            return when (inner) {
                is Adt -> {
                    NameResolver
                        .implsOf(inner.item)
                        .map(::RsImpl)
                        .filter { it.self.admits(this) }
                }
                is Prim -> named(inner.name, this, place)
                is Slice -> named(Slice.KEY, this, place)
                else -> emptyList()
            }
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            return inner.match((actual as? Ref)?.inner ?: actual)
        }

        override fun methods(
            name: String,
            place: PsiElement,
        ): List<RsMember> {
            return implMethods(name, place)
        }
    }

    /** `[A]` or `[A; 2]`. */
    data class Slice(
        val element: RsType,
    ) : RsType() {
        companion object {
            /** The name of its `impl` blocks in the index. */
            const val KEY = "[]"
        }

        override val isComplete = element.isComplete
        override val size = 1 + element.size

        override fun admits(actual: RsType): Boolean {
            return if (actual is Slice) element.admits(actual.element) else !actual.isKnown
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Slice(element.bind(given)))
        }

        override fun completedBy(other: RsType): RsType {
            return if (other is Slice) Slice(element.completedBy(other.element)) else this
        }

        override fun elementType(): RsType {
            return element
        }

        override fun implemented(wanted: Trait): Trait? {
            return implTrait(impls(wanted.item), wanted)
        }

        override fun impls(place: PsiElement): List<RsImpl> {
            return named(KEY, this, place)
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            val other = actual.nearest { it as? Slice } ?: return TypeBindings()
            return element.match(other.element)
        }

        override fun methods(
            name: String,
            place: PsiElement,
        ): List<RsMember> {
            return implMethods(name, place)
        }
    }

    /** A trait, with what its parameters and its associated types are. */
    data class Trait(
        val item: PsiElement,
        override val bindings: TypeBindings<RsType>,
    ) : RsType() {
        override val declaration: PsiElement = item
        override val size = 1 + bindings.types.values.sumOf { it.size }

        /** The associated type [name] that this trait declares. */
        fun alias(name: String): PsiElement? {
            return NameResolver
                .traitMembers(item, name)
                .firstOrNull { it.isA(E.TYPE_ALIAS) }
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Trait(
                item,
                TypeBindings(bindings.types.mapValues { it.value.bind(given) }),
            ))
        }

        /** Whether [other] is this trait, with arguments that can be the same. */
        fun isSame(other: Trait): Boolean {
            return item == other.item && bindings
                .types
                .filterKeys { it.isA(E.TYPE_PARAMETER) }
                .all { (parameter, own) ->
                    val given = other.bindings[parameter] ?: return@all true
                    own.admits(given) || given.admits(own)
                }
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            val given = actual
                .implemented(this)
                ?.bindings
                ?: return TypeBindings()
            return bindings
                .types
                .entries
                .fold(
                    TypeBindings(),
                ) { found, (parameter, own) -> given[parameter]?.let { own.match(it) + found } ?: found }
        }

        /** The functions [name] of this trait, for a value of the type [self]. */
        fun methodsFor(
            name: String,
            self: RsType,
        ): List<RsMember> {
            val given = bindings + TypeBindings(mapOf(item to self))
            return NameResolver
                .functions(item, name)
                .map { RsMember(it, given) }
        }

        override fun supertypes(): List<RsType> {
            return RsTypes.bounds(item, bindings)
        }

        /** What the associated type [name] is. */
        fun value(name: String): RsType? {
            return alias(name)?.let { bindings[it] }
        }
    }

    /** `dyn A + B` or `impl A + B`. */
    data class Traits(
        val bounds: List<RsType>,
    ) : RsType() {
        override val isComplete = bounds.all { it.isComplete }
        override val size = 1 + bounds.sumOf { it.size }

        /** Another order of the traits is the same type. */
        override fun admits(actual: RsType): Boolean {
            if (actual !is Traits) return !actual.isKnown
            return bounds.mapTo(hashSetOf()) { it.declaration } == actual.bounds.mapTo(hashSetOf()) { it.declaration }
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Traits(bounds.map { it.bind(given) }))
        }

        override fun function(): Function? {
            return bounds.firstNotNullOfOrNull { it as? Function }
        }

        override fun impls(place: PsiElement): List<RsImpl> {
            return bounds
                .mapNotNull { (it as? Trait)?.item as? RsNamedElement }
                .mapNotNull { it.name }
                .flatMap { named(RsImplIndex.dynKey(it), this, place) }
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            return bounds.fold(
                TypeBindings(),
            ) { found, bound -> bound.match(actual) + found }
        }

        override fun methods(
            name: String,
            place: PsiElement,
        ): List<RsMember> {
            return implMethods(name, place).ifEmpty { super.methods(name, place) }
        }

        override fun supertypes(): List<RsType> {
            return bounds
        }
    }

    data class Tuple(
        val items: List<RsType>,
    ) : RsType() {
        override val isComplete = items.all { it.isComplete }
        override val size = 1 + items.sumOf { it.size }

        override fun admits(actual: RsType): Boolean {
            if (actual !is Tuple) return !actual.isKnown
            return items.size == actual.items.size && items
                .zip(actual.items)
                .all { (own, other) -> own.admits(other) }
        }

        override fun bind(given: TypeBindings<RsType>): RsType {
            return limited(Tuple(items.map { it.bind(given) }))
        }

        override fun completedBy(other: RsType): RsType {
            if (isComplete || other !is Tuple || items.size != other.items.size) return this
            return Tuple(completed(items, other.items))
        }

        override fun match(actual: RsType): TypeBindings<RsType> {
            return matchAll(
                items,
                (actual as? Tuple)?.items.orEmpty(),
            )
        }
    }

    /** `!`: the code after it does not run. */
    data object Never : RsType() {
        override fun completedBy(other: RsType): RsType {
            return other
        }
    }

    data object Unknown : RsType() {
        override val isComplete = false
        override val isKnown = false

        override fun admits(actual: RsType): Boolean {
            return true
        }

        override fun completedBy(other: RsType): RsType {
            return if (other == Never) this else other
        }
    }

    /** What is the associated type [name] of [trait] for [type]? */
    private data class Question(
        val type: RsType,
        val trait: Any,
        val name: String,
    )

    private class TraitAnswer(
        val trait: Trait?,
    )
}

/** A function or a field of a type, and what the type parameters are in its code. */
class RsMember(
    val declaration: PsiElement,
    val bindings: TypeBindings<RsType>,
)

private fun completed(
    types: List<RsType>,
    others: List<RsType>,
): List<RsType> {
    return types.zip(
        others,
    ) { type, other -> type.completedBy(other) }
}

private fun matchAll(
    patterns: List<RsType>,
    actuals: List<RsType>,
): TypeBindings<RsType> {
    return patterns
        .zip(actuals)
        .fold(
            TypeBindings(),
        ) { found, (pattern, actual) -> pattern.match(actual) + found }
}

/** The `impl` blocks that the index has under [key], for [type]. */
private fun named(
    key: String,
    type: RsType,
    place: PsiElement,
): List<RsImpl> {
    val scope = if (ModuleTree.isLibrary(place)) {
        GlobalSearchScope.allScope(place.project)
    } else {
        CargoProjects.scopeOf(place)
    }
    return RsImplIndex
        .find(key, scope)
        .map(::RsImpl)
        .filter { it.self.admits(type) }
}
