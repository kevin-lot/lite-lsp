package me.kevinlot.lite.core

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.FakePsiElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The work on the types that the languages share, on a language with classes and type parameters only. */
class LiteTypeTest {
    private val shape = Declaration("Shape")
    private val iterable = Declaration("Iterable", parameters = listOf("T"))
    private val list = Declaration(
        "List",
        parameters = listOf("E"),
    ) { self -> listOf(Type(
        iterable,
        listOf(Type(self.parameters[0])),
    )) }

    @Test
    fun `a member of a supertype has the arguments of the type`() {
        val bindings = TypeHierarchy(Type(list, listOf(Type(shape)))).bindings
        assertEquals(
            "Shape",
            bindings[iterable.parameters[0]].toString(),
        )
    }

    @Test
    fun `a parameter without argument has no binding`() {
        assertNull(Type(list).bindings[list.parameters[0]])
    }

    @Test
    fun `a supertype keeps the arguments of the type`() {
        assertEquals(
            listOf("List<Shape>", "Iterable<Shape>"),
            names(Type(list, listOf(Type(shape)))),
        )
    }

    @Test
    fun `a type matches a supertype of the value`() {
        val method = Declaration("R")
        val found = Type(
            iterable,
            listOf(Type(method, isParameter = true)),
        )
            .match(Type(list, listOf(Type(shape))))
        assertEquals("Shape", found[method].toString())
    }

    @Test
    fun `a type that extends itself is there one time`() {
        val cycle = Declaration(
            "A",
        ) { self -> listOf(Type(
            Declaration("B") { listOf(Type(self)) },
        )) }
        assertEquals(listOf("A", "B"), names(Type(cycle)))
    }

    @Test
    fun `another type matches nothing`() {
        val method = Declaration("R")
        val found = Type(
            iterable,
            listOf(Type(method, isParameter = true)),
        ).match(Type(shape))
        assertEquals(
            emptyMap<PsiElement, Type>(),
            found.types,
        )
    }

    @Test
    fun `the first match of a parameter wins`() {
        val method = Declaration("R")
        val pair = Declaration("Pair", parameters = listOf("A", "B"))
        val open = Type(method, isParameter = true)
        val found = Type(pair, listOf(open, open))
            .match(Type(
                pair,
                listOf(Type(shape), Type(list)),
            ))
        assertEquals("Shape", found[method].toString())
    }

    @Test
    fun `the nearest supertypes come first and a shared one comes one time`() {
        val root = Declaration("Root")
        val left = Declaration("Left") { listOf(Type(root)) }
        val right = Declaration("Right") { listOf(Type(root)) }
        val bottom = Declaration(
            "Bottom",
        ) { listOf(Type(left), Type(right)) }
        assertEquals(
            listOf("Bottom", "Left", "Right", "Root"),
            names(Type(bottom)),
        )
    }

    @Test
    fun `the second bindings win`() {
        val first = TypeBindings.of(listOf(shape), listOf(Type(list)))
        val second = TypeBindings.of(listOf(shape), listOf(Type(iterable)))
        assertEquals(
            "Iterable",
            (first + second)[shape].toString(),
        )
    }

    private fun names(type: Type): List<String> {
        return TypeHierarchy(type)
            .types
            .map { it.toString() }
    }

    private class Declaration(
        private val label: String,
        parameters: List<String> = emptyList(),
        val supertypes: (Declaration) -> List<Type> = { emptyList() },
    ) : FakePsiElement() {
        val parameters: List<Declaration> = parameters.map { Declaration(it) }

        override fun getName(): String {
            return label
        }

        override fun getParent(): PsiElement? {
            return null
        }
    }

    private class Type(
        override val declaration: Declaration,
        private val arguments: List<Type> = emptyList(),
        private val isParameter: Boolean = false,
    ) : LiteType<Type> {
        override val bindings: TypeBindings<Type> = TypeBindings.of(declaration.parameters, arguments)
        override val size: Long = 1 + arguments.sumOf { it.size }

        override fun elementType(): Type? {
            return arguments.firstOrNull()
        }

        override fun match(actual: Type): TypeBindings<Type> {
            if (isParameter) return TypeBindings.of(listOf(declaration), listOf(actual))
            return super.match(actual)
        }

        override fun supertypes(): List<Type> {
            return declaration
                .supertypes(declaration)
                .map { it.with(bindings) }
        }

        override fun toString(): String {
            if (arguments.isEmpty()) return declaration.name
            return declaration.name + arguments.joinToString(", ", "<", ">")
        }

        private fun with(known: TypeBindings<Type>): Type {
            return known[declaration] ?: Type(
                declaration,
                arguments.map { it.with(known) },
            )
        }
    }
}
