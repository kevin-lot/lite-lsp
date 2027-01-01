package me.kevinlot.lite.core

import com.intellij.psi.PsiElement

/** A type of a language with its arguments, `List<Shape>`. It does not change: the threads can share it. */
interface LiteType<T : LiteType<T>> {
    companion object {
        /** Over this size, a type is unknown: `P<T, T>` through some aliases doubles at each one. */
        const val MAX_SIZE = 10_000
    }

    /** Each type parameter of the [declaration], with the argument that this type gives to it. */
    val bindings: TypeBindings<T>

    /** What the code declares for this type, or null when no code declares it. */
    val declaration: PsiElement?

    /** The number of types in this one, itself included: to compare two types reads them all. */
    val size: Long

    /** What a loop on a value of this type gives, or null when the type does not tell it. */
    fun elementType(): T?

    /** The direct supertypes, with the arguments of this type: `Iterable<Shape>` for `List<Shape>`. */
    fun supertypes(): List<T>

    /** The type parameters that this type names, with what [actual] has in their place: `Shape` for `Iterable<T>`. */
    fun match(actual: T): TypeBindings<T> {
        val given = TypeHierarchy(actual).bindings
        return bindings
            .types
            .entries
            .fold(
                TypeBindings(),
            ) { found, (parameter, argument) -> given[parameter]?.let { argument.match(it) + found } ?: found }
    }
}

/** What each type parameter stands for: `T` is `Shape`. */
data class TypeBindings<T : LiteType<T>>(
    val types: Map<PsiElement, T> = emptyMap(),
) {
    companion object {
        /** Each one of [parameters] with the argument at its position. One without argument has no binding. */
        fun <T : LiteType<T>> of(
            parameters: List<PsiElement>,
            arguments: List<T>,
        ): TypeBindings<T> {
            return TypeBindings(parameters.zip(arguments).toMap())
        }
    }

    operator fun get(parameter: PsiElement): T? {
        return types[parameter]
    }

    /** The bindings of both. For a parameter that both have, the one of [other] wins. */
    operator fun plus(other: TypeBindings<T>): TypeBindings<T> {
        return TypeBindings(types + other.types)
    }
}

/** A type and all its supertypes. A type that extends itself, as the user types it, does not stop the work. */
class TypeHierarchy<T : LiteType<T>>(
    val type: T,
) {
    /** The nearest first, each declaration one time. */
    val types: List<T> by lazy {
        val seen = hashSetOf<Any>(type.declaration ?: type)
        val found = mutableListOf(type)
        var next = 0
        while (next < found.size) {
            found += found[next]
                .supertypes()
                .filter { seen.add(it.declaration ?: it) }
            next++
        }
        found
    }

    /** What the type parameters of all these types stand for: a member of a supertype has its type with them. */
    val bindings: TypeBindings<T> by lazy { types.fold(
        TypeBindings(),
    ) { found, each -> found + each.bindings } }
}
