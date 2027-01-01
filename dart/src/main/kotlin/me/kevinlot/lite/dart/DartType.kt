package me.kevinlot.lite.dart

import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteType
import me.kevinlot.lite.core.RecursionGuard
import me.kevinlot.lite.core.TypeBindings
import me.kevinlot.lite.core.TypeHierarchy
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.dart.DartElementTypes as E

private const val FUTURE_OR = "FutureOr"

private val FUTURES = setOf("Future", FUTURE_OR)

private val ITERATED = setOf("Iterable", "Stream")

private val MAP = setOf("Map")

/** The fields of `typedef R = (R, R)` have no end. */
private val RECORD_GUARD = RecursionGuard(maxRuns = 1_000)

/** A class with its arguments, a function, a type parameter, a record, or unknown. */
sealed class DartType : LiteType<DartType> {
    companion object {
        /** The first known type, else the first one that still has a bound. */
        fun best(types: List<DartType>): DartType {
            return types.firstOrNull { it.isKnown } ?: types.firstOrNull { it != Unknown } ?: Unknown
        }

        fun isFuture(name: String?): Boolean {
            return name in FUTURES
        }
    }

    override val bindings: TypeBindings<DartType>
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

    open val name: String?
        get() {
            return null
        }

    override val size: Long
        get() {
            return 1
        }

    /** Whether a receiver of this type surely takes [value]. The arguments do not count. */
    abstract fun accepts(value: TypeHierarchy<DartType>): Boolean

    /** The type as a map, for its key and its value: `Map<Id, User>` for `class Users implements Map<Id, User>`. */
    fun asMap(): Cls? {
        return instanceOf(MAP)
    }

    /** What `await` gives: the value of a `Future`, or the type itself. */
    fun awaited(): DartType {
        return instanceOf(FUTURES)
            ?.arguments
            ?.first()
            ?: this
    }

    override fun elementType(): DartType? {
        return null
    }

    /** The supertypes that give no code: what `implements` names, and what `on` asks for. */
    open fun interfaces(): List<DartType> {
        return emptyList()
    }

    inline fun orElse(other: () -> DartType): DartType {
        return if (isKnown) this else best(listOf(other(), this))
    }

    /** The supertypes whose code the type has, in the order of Dart. */
    open fun parents(): List<DartType> {
        return emptyList()
    }

    override fun supertypes(): List<DartType> {
        return parents() + interfaces()
    }

    protected fun instanceOf(names: Set<String>): Cls? {
        return TypeHierarchy(this)
            .types
            .filterIsInstance<Cls>()
            .firstOrNull { it.arguments.isNotEmpty() && it.name in names }
    }

    /** A class, mixin, enum, extension or extension type. The code does not tell the [arguments] that are missing. */
    data class Cls(
        val decl: PsiElement,
        val arguments: List<DartType> = emptyList(),
    ) : DartType() {
        override val size: Long = 1 + arguments.sumOf { it.size }

        override val bindings: TypeBindings<DartType>
            get() {
                val parameters = DartResolver.typeParameters(decl)
                val missing = parameters
                    .drop(arguments.size)
                    .map { Param(it, isFree = true) }
                return TypeBindings.of(parameters, arguments + missing)
            }

        override val declaration: PsiElement
            get() {
                return decl
            }

        override val name: String?
            get() {
                return decl
                    .child(E.COMPONENT_NAME)
                    ?.text
            }

        /** The one whose constructor `super(…)` runs, when the code writes it. */
        val superclass: DartType?
            get() {
                val type = decl.child(E.SUPERCLASS) ?: decl.child(E.MIXIN_APPLICATION)
                return type
                    ?.child(E.TYPE)
                    ?.let { DartTypes.resolve(it, bindings) }
            }

        override fun accepts(value: TypeHierarchy<DartType>): Boolean {
            return name == "Object" || value.types.any { it.declaration == decl }
        }

        /** What a loop gives. Without the SDK, the only argument is the best answer. */
        override fun elementType(): DartType? {
            return instanceOf(ITERATED)
                ?.arguments
                ?.first()
                ?: arguments.singleOrNull()
        }

        override fun interfaces(): List<DartType> {
            return clause(E.ON_MIXINS) + clause(E.INTERFACES)
        }

        /** `FutureOr<R>` takes an `R` as well as a `Future<R>`. */
        override fun match(actual: DartType): TypeBindings<DartType> {
            val value = arguments.firstOrNull()
            if (name == FUTURE_OR && value != null) return value.match(actual.awaited())
            return super.match(actual)
        }

        /** The last mixin hides the others, and a mixin hides the superclass. */
        override fun parents(): List<DartType> {
            val written = clause(E.MIXINS).asReversed() + listOfNotNull(superclass?.takeIf { it.isKnown })
            val root = when {
                decl.isA(E.ENUM_DEFINITION) -> DartTypes.core(decl, "Enum")
                written.isEmpty() -> DartTypes.core(decl, "Object")
                else -> null
            }
            return written + listOfNotNull(root?.takeIf { it.decl != decl })
        }

        private fun clause(kind: IElementType): List<DartType> {
            val application = decl.child(E.MIXIN_APPLICATION)
            return listOfNotNull(
                decl.child(kind),
                application?.child(kind),
            )
                .flatMap { it.childrenOf(E.TYPE) }
                .map { DartTypes.resolve(it, bindings) }
                .filter { it.isKnown }
        }
    }

    /** `R Function(A)`: the types of its positional parameters, and its result. */
    data class Function(
        val parameters: List<DartType>,
        val result: DartType,
    ) : DartType() {
        override val size: Long = 1 + result.size + parameters.sumOf { it.size }

        override fun accepts(value: TypeHierarchy<DartType>): Boolean {
            return value.type is Function
        }

        override fun match(actual: DartType): TypeBindings<DartType> {
            if (actual !is Function) return TypeBindings()
            return parameters
                .zip(actual.parameters)
                .fold(
                    result.match(actual.result),
                ) { found, (parameter, given) -> parameter.match(given) + found }
        }
    }

    /** A type parameter: of the code around, or of a declaration used without its argument when [isFree]. */
    data class Param(
        val param: PsiElement,
        val isFree: Boolean = false,
    ) : DartType() {
        override val declaration: PsiElement
            get() {
                return param
            }

        override val isKnown: Boolean
            get() {
                return !isFree
            }

        override fun accepts(value: TypeHierarchy<DartType>): Boolean {
            val bound = TypeHierarchy<DartType>(this)
                .types
                .firstOrNull { it !is Param }
            return bound?.accepts(value) != false
        }

        override fun match(actual: DartType): TypeBindings<DartType> {
            if (actual.isKnown) return TypeBindings.of(listOf(param), listOf(actual))
            return TypeBindings()
        }

        /** `Shape` for `<T extends Shape>`, and `Object` without a bound. */
        override fun parents(): List<DartType> {
            val bound = param
                .parent
                ?.child(E.TYPE)
                ?.let { DartTypes.resolve(it, TypeBindings()) }
            return listOfNotNull(bound ?: DartTypes.core(param, "Object"))
        }
    }

    /** A record: its type as written, or its literal, with the type parameters known there in [bindings]. */
    data class Record(
        val node: PsiElement,
        override val bindings: TypeBindings<DartType> = TypeBindings(),
    ) : DartType() {
        override val size: Long = 1 + bindings.types.values.sumOf { it.size }

        override val declaration: PsiElement
            get() {
                return node
            }

        override fun accepts(value: TypeHierarchy<DartType>): Boolean {
            val other = value.type as? Record ?: return false
            return DartPatterns.fieldNames(this).toSet() == DartPatterns.fieldNames(other).toSet()
        }

        override fun match(actual: DartType): TypeBindings<DartType> {
            if (actual !is Record) return TypeBindings()
            return RECORD_GUARD.run(
                TypeBindings(),
            ) { DartPatterns.fieldNames(this).fold(
                TypeBindings(),
            ) { found, name -> field(name).match(actual.field(name)) + found } }
        }

        override fun parents(): List<DartType> {
            val root = DartTypes.core(node, "Object")
            return listOfNotNull(root)
        }

        private fun field(name: String): DartType {
            return DartPatterns
                .recordField(this, name)
                ?.let { DartTypes.declared(it, this) }
                ?: Unknown
        }
    }

    data object Unknown : DartType() {
        override val isKnown: Boolean
            get() {
                return false
            }

        override fun accepts(value: TypeHierarchy<DartType>): Boolean {
            return true
        }
    }
}
