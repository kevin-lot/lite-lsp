package me.kevinlot.lite.typescript.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteType
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.typescript.parser.TsElementTypes as E
import me.kevinlot.lite.typescript.psi.TsClass
import me.kevinlot.lite.typescript.psi.TsElement
import me.kevinlot.lite.typescript.psi.TsFunction
import me.kevinlot.lite.typescript.psi.TsNamedDecl

/** No supertype links these types of the library: a loop takes each of them. */
private val ITERATED = setOf(
    "Array",
    "ArrayIterator",
    "ArrayLike",
    "AsyncGenerator",
    "AsyncIterable",
    "AsyncIterableIterator",
    "Generator",
    "HTMLCollectionOf",
    "Iterable",
    "IterableIterator",
    "Iterator",
    "NodeListOf",
    "ReadonlyArray",
    "ReadonlySet",
    "Set",
    "SetIterator",
)

private val MAPS = setOf("Map", "ReadonlyMap")

private val PROMISES = setOf("Promise", "PromiseLike")

/** Just enough types to find members: declared, inferred from initializers, calls, `new`, `await`, callbacks. */
sealed class TsType : LiteType<TsType> {
    companion object {
        /** A type can contain itself: as a part, as the type of its property, as its result, or as its promise. */
        private val AWAIT_GUARD = RecursionGuard()
        private val MEMBER_GUARD = RecursionGuard(maxRuns = 1_000)
        private val STRUCTURE_GUARD = RecursionGuard(maxRuns = 1_000)

        /** A type that is too large is unknown. */
        fun sized(type: TsType): TsType {
            return type.takeIf { it.size <= LiteType.MAX_SIZE } ?: Unknown
        }

        /** The known ones of [parts], each one time. */
        fun union(parts: List<TsType>): TsType {
            val flat = parts
                .flatMap { if (it is Union) it.parts else listOf(it) }
                .filter { it.isKnown }
                .distinct()
            return when (flat.size) {
                0 -> parts.firstOrNull { it != Unknown } ?: Unknown
                1 -> flat[0]
                else -> sized(Union(flat))
            }
        }
    }

    override val bindings: TypeBindings<TsType>
        get() {
            return TypeBindings()
        }

    override val declaration: PsiElement?
        get() {
            return null
        }

    /** Whether the code tells what the value is. */
    open val isKnown: Boolean
        get() {
            return true
        }

    override val size: Long
        get() {
            return 1
        }

    /** What `x[key]` gives; no [key] when the code does not write it. */
    open fun at(key: String?): TsType {
        return key
            ?.let(::property)
            ?.takeIf { it.isKnown }
            ?: indexed(key)
            ?: elementType()
            ?: Unknown
    }

    /** What `await` gives: the value of a `Promise`, or the type itself. */
    open fun awaited(): TsType {
        return AWAIT_GUARD.run(this) { promised()?.awaited() ?: this }
    }

    /** The same type, with what [given] has in the place of its type parameters. */
    open fun bind(given: TypeBindings<TsType>): TsType {
        return this
    }

    override fun elementType(): TsType? {
        return null
    }

    /** What `...rest` takes in `[a, b, ...rest]`: this type without its first [count] elements. */
    open fun from(count: Int): TsType {
        return this
    }

    override fun match(actual: TsType): TypeBindings<TsType> {
        return TypeBindings()
    }

    /** The members of this name: several when the type is a union, or when the code declares it several times. */
    open fun members(name: String): List<TsMember> {
        return MEMBER_GUARD.run(
            emptyList(),
        ) { own(name, this).ifEmpty { inherited(name) } }
    }

    /** What [name] gives when a value of this type is its qualifier. */
    open fun property(name: String): TsType {
        val types = members(name).map { it.type }
        // the setter of a property can come before its getter
        return types.firstOrNull { it.isKnown }
            ?: types.firstOrNull()
            ?: indexed(name)
            ?: Unknown
    }

    /** What a call of a value of this type runs. */
    fun signature(kind: TsCallKind): Function? {
        return TypeHierarchy(this)
            .types
            .firstNotNullOfOrNull { it.ownSignature(kind, this) }
    }

    override fun supertypes(): List<TsType> {
        return emptyList()
    }

    /** What [key] gives in `{ [key: string]: T }`; each key when it is null. */
    protected open fun indexed(key: String?): TsType? {
        return null
    }

    protected fun instanceOf(names: Set<String>): Cls? {
        return TypeHierarchy(this)
            .types
            .filterIsInstance<Cls>()
            .firstOrNull { it.name in names && it.arguments.isNotEmpty() }
    }

    /** What the properties and the signatures of this type name, with what [actual] has in their place. */
    protected fun matchStructure(actual: TsType): TypeBindings<TsType> {
        return STRUCTURE_GUARD.run(
            TypeBindings(),
        ) {
            val signatures = TsCallKind
                .entries
                .mapNotNull { signature(it)?.match(actual) }
            val names = (this as? Obj ?: actual as? Obj)
                ?.names
                .orEmpty()
            val properties = names.map { property(it).match(actual.property(it)) }
            (signatures + properties).fold(
                indexed(null)?.match(actual.at(null)) ?: TypeBindings(),
            ) { found, each -> each + found }
        }
    }

    /** The members of this name that this type itself declares; [self] is what `this` is in them. */
    protected open fun own(
        name: String,
        self: TsType,
    ): List<TsMember> {
        return emptyList()
    }

    protected open fun ownSignature(
        kind: TsCallKind,
        self: TsType,
    ): Function? {
        return null
    }

    /** The nearest one. That of a class has the code, and that of an interface only its type. */
    private fun inherited(name: String): List<TsMember> {
        val found = TypeHierarchy(this)
            .types
            .drop(1)
            .filter { it.own(name, this).isNotEmpty() }
        val nearest = found
            .firstOrNull { (it.declaration as? TsClass)?.isInterface == false }
            ?: found.firstOrNull()
        return nearest
            ?.own(name, this)
            .orEmpty()
    }

    private fun promised(): TsType? {
        return instanceOf(PROMISES)
            ?.arguments
            ?.first()
    }

    /** An instance of a class, an interface, an enum, or an ES5 function. */
    data class Cls(
        val decl: PsiElement,
        val arguments: List<TsType> = emptyList(),
    ) : TsType() {
        override val size: Long = 1 + arguments.sumOf { it.size }

        override val bindings: TypeBindings<TsType>
            get() {
                return declarations.fold(
                    TypeBindings(),
                ) { found, each -> found + TsTypes.completed(
                    (each as? TsElement)?.typeParameters.orEmpty(),
                    arguments,
                ) }
            }

        override val declaration: PsiElement
            get() {
                return decl
            }

        val name: String?
            get() {
                return (decl as? TsNamedDecl)?.name
            }

        /** An interface can have several. */
        private val declarations: List<PsiElement>
            get() {
                return (decl as? TsClass)?.let(TsTypes::merged) ?: listOf(decl)
            }

        override fun bind(given: TypeBindings<TsType>): TsType {
            if (arguments.isEmpty()) return this
            return sized(copy(
                arguments = arguments.map { it.bind(given) },
            ))
        }

        override fun elementType(): TsType? {
            if (name == "String") return this
            instanceOf(ITERATED)?.let { return it.arguments.first() }
            return instanceOf(MAPS)?.let { Tuple(decl, it.arguments) }
        }

        override fun indexed(key: String?): TsType? {
            return TypeHierarchy<TsType>(this)
                .types
                .filterIsInstance<Cls>()
                .firstNotNullOfOrNull { type ->
                    type
                        .declarations
                        .firstNotNullOfOrNull { (it as? TsClass)?.body?.let { b -> TsTypes.indexType(b, key) } }
                        ?.let { TsTypes.resolve(it, type.scope(this)) }
                }
        }

        override fun match(actual: TsType): TypeBindings<TsType> {
            if (arguments.isEmpty()) return TypeBindings()
            val same = TypeHierarchy(actual)
                .types
                .firstOrNull { it is Cls && it.decl in declarations }
            return when {
                same != null -> arguments(same.bindings)
                name in ITERATED -> actual.elementType()?.let { arguments.first().match(it) } ?: TypeBindings()
                name in PROMISES -> actual.promised()?.let { arguments.first().match(it) } ?: TypeBindings()
                actual is Cls -> TypeBindings()
                else -> matchStructure(actual)
            }
        }

        override fun members(name: String): List<TsMember> {
            return super
                .members(name)
                .ifEmpty {
                    TsTypes
                        .global("Object", decl)
                        .takeIf { decl is TsClass && it != this }
                        ?.members(name)
                        .orEmpty()
                }
        }

        override fun own(
            name: String,
            self: TsType,
        ): List<TsMember> {
            val found = declarations.flatMap { TsMembers.ofInstance(it, name) }
            if (found.isEmpty()) return emptyList()
            val scope = scope(self)
            return found.map { TsMember(it, scope) }
        }

        override fun ownSignature(
            kind: TsCallKind,
            self: TsType,
        ): Function? {
            return declarations
                .firstNotNullOfOrNull { (it as? TsClass)?.takeIf { c -> c.isInterface }?.child(E.OBJECT_TYPE)
                    ?.let { body -> (body as TsElement).child(kind.member) } }
                ?.let { Function.of(it, scope(self)) }
        }

        override fun supertypes(): List<TsType> {
            val scope = scope(this)
            return declarations
                .filterIsInstance<TsClass>()
                .flatMap { TsTypes.supertypes(it, scope) }
                .filter { it.isKnown }
        }

        private fun arguments(given: TypeBindings<TsType>): TypeBindings<TsType> {
            return bindings
                .types
                .entries
                .fold(
                    TypeBindings(),
                ) { found, (parameter, argument) -> given[parameter]?.let { argument.match(it) + found } ?: found }
        }

        /** What the type parameters and `this` stand for in the code of the class. */
        private fun scope(self: TsType): TypeBindings<TsType> {
            return bindings + TypeBindings(declarations.associateWith { self })
        }
    }

    /**
     * Something to call: a function, a function type or a signature. [created] is the class whose constructor it is.
     * The result of a function without a written type needs its body: only a call reads it.
     */
    data class Function(
        val sig: PsiElement,
        override val bindings: TypeBindings<TsType>,
        val created: PsiElement? = null,
    ) : TsType() {
        companion object {
            /** [sig] in [scope], with its own type parameters open. */
            fun of(
                sig: PsiElement,
                scope: TypeBindings<TsType> = TypeBindings(),
                created: PsiElement? = null,
            ): Function {
                val open = ((created ?: sig) as? TsElement)
                    ?.typeParameters
                    .orEmpty()
                val known = scope.visible(sig)
                return Function(
                    sig,
                    known + TypeBindings.of(open, open.map { Param(it) }),
                    created,
                )
            }
        }

        override val size: Long = 1 + bindings.types.values.sumOf { it.size }

        /** The type parameters that a call gives. */
        val open: List<TsNamedDecl>
            get() {
                return ((created ?: sig) as? TsElement)
                    ?.typeParameters
                    .orEmpty()
            }

        val parameters: List<TsNamedDecl>
            get() {
                return (sig as? TsElement)
                    ?.parameters
                    .orEmpty()
            }

        /** What the function gives: the instance, the written type, or the type of what it returns. */
        val result: TsType
            get() {
                if (created != null) return sized(Cls(
                    created,
                    open.map { bindings[it] ?: Param(it) },
                ))
                val written = when (sig.node.elementType) {
                    E.CONSTRUCTOR_TYPE,
                    E.FUNCTION_TYPE -> TsTypes.types(sig).lastOrNull()
                    else -> (sig as? TsElement)?.typeNode
                }
                if (written != null) return TsTypes.resolve(written, bindings)
                return (sig as? TsFunction)
                    ?.let { TsTypes.returned(it).bind(bindings) }
                    ?: Unknown
            }

        override fun bind(given: TypeBindings<TsType>): Function {
            val bound = bindings
                .types
                .mapValues { it.value.bind(given) }
            val all = copy(bindings = given.visible(sig) + TypeBindings(bound))
            return all.takeIf { it.size <= LiteType.MAX_SIZE } ?: copy(bindings = TypeBindings())
        }

        override fun match(actual: TsType): TypeBindings<TsType> {
            if (bindings.types.isEmpty()) return TypeBindings()
            val kind = if (sig.isA(E.CONSTRUCTOR_TYPE) || sig.isA(E.CONSTRUCT_SIGNATURE)) {
                TsCallKind.CONSTRUCT
            } else {
                TsCallKind.CALL
            }
            val other = actual.signature(kind) ?: return TypeBindings()
            return STRUCTURE_GUARD.run(
                TypeBindings(),
            ) {
                parameters
                    .indices
                    .filter { other.parameters.getOrNull(it)?.typeNode != null }
                    .fold(
                        result.match(other.result),
                    ) { found, index -> parameter(index).match(other.parameter(index)) + found }
            }
        }

        override fun own(
            name: String,
            self: TsType,
        ): List<TsMember> {
            return TsMembers
                .es5(sig, name, isStatic = true)
                .map { TsMember(it, TypeBindings()) }
                .ifEmpty { TsTypes.global("Function", sig).members(name) }
        }

        override fun ownSignature(
            kind: TsCallKind,
            self: TsType,
        ): Function? {
            val isConstructor = created != null || sig.isA(E.CONSTRUCTOR_TYPE) || sig.isA(E.CONSTRUCT_SIGNATURE)
            return when (kind) {
                TsCallKind.CALL -> takeIf { !isConstructor }
                TsCallKind.CONSTRUCT -> if (isConstructor) this else takeIf { TsMembers.isEs5Class(sig) }?.copy(
                    created = sig,
                )
            }
        }

        /** The type of the argument at [index]: past the end, an element of the rest parameter. */
        fun parameter(index: Int): TsType {
            val last = parameters.lastIndex
            val rest = parameters
                .getOrNull(last)
                ?.takeIf { it.isRest }
            if (rest != null && index >= last) return written(rest).at((index - last).toString())
            return parameters
                .getOrNull(index)
                ?.let(::written)
                ?: Unknown
        }

        /** The type of all the arguments from [index]: what a rest parameter at this place takes. */
        fun parametersFrom(index: Int): TsType {
            val (rests, items) = parameters.partition { it.isRest }
            val rest = rests
                .firstOrNull()
                ?.let(::written)
            if (rest != null && index >= items.size) return rest.from(index - items.size)
            return Tuple(
                sig,
                items.drop(index).map(::written),
                rest?.elementType(),
            )
        }

        private fun written(parameter: TsNamedDecl): TsType {
            return TsTypes.resolve(parameter.typeNode, bindings)
        }
    }

    /** A type of the language embedding JavaScript (see [TsHostType]). */
    data class Host(
        val type: TsHostType,
    ) : TsType() {
        override fun own(
            name: String,
            self: TsType,
        ): List<TsMember> {
            return type
                .hostMembers(name)
                .map { TsMember(it, TypeBindings()) }
        }
    }

    /** An object: its type as written, its literal, or the `{ [K in …]: T }` whose keys the code does not tell. */
    data class Obj(
        val node: PsiElement,
        override val bindings: TypeBindings<TsType> = TypeBindings(),
    ) : TsType() {
        private companion object {
            /** The properties of a literal that give the type of all of them. */
            const val SAMPLE = 8

            val MEMBERS = TokenSet.orSet(
                TsNamedDecl.MEMBERS,
                TokenSet.create(
                    E.PROPERTY_ASSIGNMENT,
                    E.SHORTHAND_PROPERTY,
                ),
            )
        }

        override val size: Long = 1 + bindings.types.values.sumOf { it.size }

        override val declaration: PsiElement
            get() {
                return node
            }

        val names: List<String>
            get() {
                return node
                    .children
                    .filter { it.node.elementType in MEMBERS }
                    .mapNotNull { (it as TsNamedDecl).name }
            }

        override fun at(key: String?): TsType {
            if (key != null || indexed(null) != null) return super.at(key)
            return union(names.take(SAMPLE).map(::property))
        }

        override fun bind(given: TypeBindings<TsType>): TsType {
            val bound = bindings
                .types
                .mapValues { it.value.bind(given) }
            return sized(copy(
                bindings = given.visible(node) + TypeBindings(bound),
            ))
        }

        override fun indexed(key: String?): TsType? {
            return TsTypes
                .indexType(node, key)
                ?.let { TsTypes.resolve(it, bindings) }
        }

        override fun match(actual: TsType): TypeBindings<TsType> {
            if (bindings.types.isEmpty()) return TypeBindings()
            return matchStructure(actual)
        }

        override fun own(
            name: String,
            self: TsType,
        ): List<TsMember> {
            return node
                .children
                .flatMap { child ->
                    when {
                        child.isA(E.SPREAD) -> {
                            val spread = TsTypes
                                .operands(child)
                                .firstOrNull()
                            TsTypes
                                .of(spread)
                                .members(name)
                        }
                        child.node.elementType !in MEMBERS || (child as TsNamedDecl).name != name -> emptyList()
                        else -> listOf(TsMember(child, bindings))
                    }
                }
        }

        override fun ownSignature(
            kind: TsCallKind,
            self: TsType,
        ): Function? {
            return (node as? TsElement)
                ?.child(kind.member)
                ?.let { Function.of(it, bindings) }
        }
    }

    /** A type parameter: of the code around, or of a declaration used without its argument when [isFree]. */
    data class Param(
        val param: PsiElement,
        val isFree: Boolean = false,
    ) : TsType() {
        override val declaration: PsiElement
            get() {
                return param
            }

        override val isKnown: Boolean
            get() {
                return !isFree
            }

        /** `Shape` for `<T extends Shape>`. */
        private val bound: TsType
            get() {
                return TypeHierarchy<TsType>(this)
                    .types
                    .firstOrNull { it !is Param }
                    ?: Unknown
            }

        override fun at(key: String?): TsType {
            return bound.at(key)
        }

        override fun bind(given: TypeBindings<TsType>): TsType {
            return given[param] ?: this
        }

        override fun elementType(): TsType? {
            return bound.elementType()
        }

        override fun match(actual: TsType): TypeBindings<TsType> {
            if (actual.isKnown) return TypeBindings.of(listOf(param), listOf(actual))
            return TypeBindings()
        }

        override fun members(name: String): List<TsMember> {
            return bound.members(name)
        }

        override fun property(name: String): TsType {
            return bound.property(name)
        }

        override fun supertypes(): List<TsType> {
            val bound = TsTypes
                .constraint(param)
                ?.let { TsTypes.resolve(it) }
            return listOfNotNull(bound?.takeIf { it.isKnown })
        }
    }

    /** A class itself, an enum object, a namespace, a module (`import * as m`). */
    data class Static(
        val decl: PsiElement,
    ) : TsType() {
        override val declaration: PsiElement
            get() {
                return decl
            }

        override fun own(
            name: String,
            self: TsType,
        ): List<TsMember> {
            return TsMembers
                .ofStatic(decl, name)
                .map { TsMember(it, TypeBindings()) }
        }

        /** A class without a constructor has the one of its superclass. */
        override fun ownSignature(
            kind: TsCallKind,
            self: TsType,
        ): Function? {
            if (kind == TsCallKind.CALL || decl !is TsClass) return null
            val instance = Cls(
                decl,
                decl.typeParameters.map { Param(it) },
            )
            return TypeHierarchy<TsType>(instance)
                .types
                .filterIsInstance<Cls>()
                .firstNotNullOfOrNull { type -> TsMembers.constructorOf(type.decl)?.let { Function.of(
                    it,
                    type.bindings,
                    created = decl,
                ) } }
                ?: Function.of(decl, created = decl)
        }

        override fun supertypes(): List<TsType> {
            return (decl as? TsClass)
                ?.takeIf { !it.isInterface }
                ?.let(TsTypes::superclass)
                ?.let { listOf(Static(it)) }
                .orEmpty()
        }
    }

    /** `[A, B, ...C[]]`, where [rest] is `C`. It has the members of an array, that the library around [place] has. */
    data class Tuple(
        val place: PsiElement,
        val items: List<TsType>,
        val rest: TsType? = null,
    ) : TsType() {
        override val size: Long = 1 + items.sumOf { it.size } + (rest?.size ?: 0)

        override fun at(key: String?): TsType {
            val index = key?.toIntOrNull() ?: return super.at(key)
            return items.getOrNull(index) ?: rest ?: Unknown
        }

        override fun bind(given: TypeBindings<TsType>): TsType {
            return sized(copy(
                items = items.map { it.bind(given) },
                rest = rest?.bind(given),
            ))
        }

        override fun elementType(): TsType {
            return union(items + listOfNotNull(rest))
        }

        override fun from(count: Int): TsType {
            return copy(items = items.drop(count))
        }

        override fun match(actual: TsType): TypeBindings<TsType> {
            val others = (actual as? Tuple)?.rest ?: actual.at(items.size.toString())
            return items
                .withIndex()
                .fold(
                    rest?.match(others) ?: TypeBindings(),
                ) { found, (index, item) -> item.match(actual.at(index.toString())) + found }
        }

        override fun supertypes(): List<TsType> {
            val array = TsTypes.global("Array", place, listOf(elementType()))
            return listOf(array).filter { it.isKnown }
        }
    }

    /** One of [parts], or all of them: an intersection has the same members. */
    data class Union(
        val parts: List<TsType>,
    ) : TsType() {
        override val size: Long = 1 + parts.sumOf { it.size }

        override fun at(key: String?): TsType {
            return union(parts.map { it.at(key) })
        }

        override fun awaited(): TsType {
            return union(parts.map { it.awaited() })
        }

        override fun bind(given: TypeBindings<TsType>): TsType {
            return union(parts.map { it.bind(given) })
        }

        override fun elementType(): TsType {
            return union(parts.mapNotNull { it.elementType() })
        }

        override fun from(count: Int): TsType {
            return union(parts.map { it.from(count) })
        }

        /** `T | T[]`: a part that tells more than `T` wins, as an array is a `T` too. */
        override fun match(actual: TsType): TypeBindings<TsType> {
            val (open, others) = parts.partition { it is Param }
            return (others + open).fold(
                TypeBindings(),
            ) { found, part -> part.match(actual) + found }
        }

        override fun members(name: String): List<TsMember> {
            return MEMBER_GUARD.run(
                emptyList(),
            ) { parts.flatMap { it.members(name) } }
        }

        override fun property(name: String): TsType {
            return union(parts.map { it.property(name) })
        }

        override fun supertypes(): List<TsType> {
            return parts
        }
    }

    data object Unknown : TsType() {
        override val isKnown: Boolean
            get() {
                return false
            }
    }
}

/** What runs a signature: `f()` or `new F()`. */
enum class TsCallKind(
    val member: IElementType,
) {
    CALL(E.CALL_SIGNATURE),
    CONSTRUCT(E.CONSTRUCT_SIGNATURE),
}

/** A member found on a type: its declaration, and what the type parameters and `this` stand for in it. */
data class TsMember(
    val element: PsiElement,
    val bindings: TypeBindings<TsType>,
) {
    val type: TsType
        get() {
            return TsTypes.ofMember(element, bindings)
        }
}

/** The ones that the code of [node] can name: the others would only make the type larger. */
private fun TypeBindings<TsType>.visible(node: PsiElement): TypeBindings<TsType> {
    val visible = types.filterKeys { key ->
        val list = key.parent
        val owner = when {
            !key.isA(E.TYPE_PARAMETER) -> key
            list.isA(E.TYPE_PARAMETER_LIST) -> list.parent
            else -> list
        }
        PsiTreeUtil.isAncestor(owner, node, false)
    }
    return TypeBindings(visible)
}
