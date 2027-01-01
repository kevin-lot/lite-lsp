package me.kevinlot.lite.core

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import org.junit.Assert.assertEquals
import org.junit.Test

/** The walks that the languages share, on a language with classes and methods only. */
class LiteHierarchyTest {
    private val scope = LocalSearchScope.EMPTY

    @Test
    fun `a member in a cycle of types does not override itself`() {
        val first = Type("A", "run")
        val second = Type("B", supertypes = listOf(first))
        first.supertypes = listOf(second)
        val hierarchy = Hierarchy(first, second)
        assertEquals(
            emptyList<PsiElement>(),
            hierarchy.overridden(first.method("run")),
        )
        assertEquals(
            listOf(second, first),
            hierarchy.inheritors(first, scope),
        )
    }

    @Test
    fun `a member overrides the nearest one of each branch`() {
        val top = Type("Top", "run")
        val left = Type("Left", "run", supertypes = listOf(top))
        val right = Type("Right", supertypes = listOf(top))
        val bottom = Type(
            "Bottom",
            "run",
            supertypes = listOf(left, right),
        )
        val hierarchy = Hierarchy(top, left, right, bottom)
        val run = bottom.method("run")
        assertEquals(
            listOf("Left.run", "Top.run"),
            hierarchy.overridden(run).map { it.toString() },
        )
        assertEquals(
            listOf("Left.run", "Top.run"),
            hierarchy.ancestors(run).map { it.toString() },
        )
    }

    @Test
    fun `a member without a type overrides nothing`() {
        val alone = Method("run", null)
        val hierarchy = Hierarchy(Type("A", "run"))
        assertEquals(
            emptyList<PsiElement>(),
            hierarchy.overridden(alone),
        )
        assertEquals(
            emptyList<PsiElement>(),
            hierarchy.overriders(alone, scope),
        )
    }

    @Test
    fun `the overriders are in the direct and the indirect subtypes`() {
        val top = Type("Top", "run", "stop")
        val middle = Type("Middle", supertypes = listOf(top))
        val bottom = Type(
            "Bottom",
            "run",
            supertypes = listOf(middle),
        )
        val other = Type("Other", "run")
        val hierarchy = Hierarchy(top, middle, bottom, other)
        assertEquals(
            listOf(middle, bottom),
            hierarchy.inheritors(top, scope),
        )
        assertEquals(
            listOf("Bottom.run"),
            hierarchy.overriders(top.method("run"), scope).map { it.toString() },
        )
        assertEquals(
            emptyList<PsiElement>(),
            hierarchy.overriders(top.method("stop"), scope),
        )
    }

    private class Hierarchy(
        private vararg val all: Type,
    ) : LiteHierarchy() {
        override fun direct(
            type: PsiElement,
            scope: SearchScope,
        ): List<PsiElement> {
            return all.filter { type in it.supertypes }
        }

        override fun inheritorsAt(
            user: PsiElement,
            type: PsiElement,
        ): List<PsiElement> {
            return emptyList()
        }

        override fun isType(element: PsiElement): Boolean {
            return element is Type
        }

        override fun members(
            type: PsiElement,
            member: PsiElement,
        ): List<PsiElement> {
            return (type as Type).methods
        }

        override fun overrides(
            member: PsiElement,
            base: PsiElement,
        ): Boolean {
            return (member as Method).name == (base as Method).name
        }

        override fun ownerOf(member: PsiElement): PsiElement? {
            return (member as? Method)?.owner
        }

        override fun supertypes(type: PsiElement): List<PsiElement> {
            return (type as Type).supertypes
        }
    }

    private class Method(
        private val label: String,
        val owner: Type?,
    ) : FakePsiElement() {
        override fun getName(): String {
            return label
        }

        override fun getParent(): PsiElement? {
            return owner
        }

        override fun toString(): String {
            return "$owner.$label"
        }
    }

    private class Type(
        private val label: String,
        vararg methods: String,
        var supertypes: List<Type> = emptyList(),
    ) : FakePsiElement() {
        val methods: List<Method> = methods.map { Method(it, this) }

        override fun getParent(): PsiElement? {
            return null
        }

        fun method(name: String): Method {
            return methods.first { it.name == name }
        }

        override fun toString(): String {
            return label
        }
    }
}
