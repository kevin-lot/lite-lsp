package me.kevinlot.lite.python

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PsiTestUtil
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import me.kevinlot.lite.core.implementations
import me.kevinlot.lite.core.tempPsi
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Inheritance: Go to Implementation, an override to what it overrides, usages and rename through the overrides. */
@RunWith(JUnit4::class)
class PyInheritanceTest : PyTestCase() {
    private val shapes = """
        from abc import ABC, abstractmethod

        class Shape(ABC):
            sides = 0

            def __init__(self): pass

            @abstractmethod
            def area(self): ...

            @property
            def name(self): return "shape"

            @staticmethod
            def unit(): return "cm"

            @classmethod
            def make(cls): return cls()

            async def load(self): pass
        """
        .trimIndent() + "\n"

    private val impl = """
        import pkg.shapes
        import pkg.shapes as s
        from pkg.shapes import Shape
        from pkg.shapes import Shape as Base
        from typing import Generic

        class Square(Shape):
            sides = 4

            def __init__(self): pass

            def area(self): return 1

            @property
            def name(self): return "square"

            @staticmethod
            def unit(): return "mm"

            @classmethod
            def make(cls): return cls()

            async def load(self): pass

        class Circle(pkg.shapes.Shape, object, metaclass=type):
            def area(self): return 3

        class Ring(Circle): pass

        class Disc(Ring):
            def area(self): return 2

        class Aliased(Base): pass

        class Qualified(s.Shape): pass

        class Holder(Generic[Shape]):
            shape: Shape = Shape()
            def area(self): return 0
        """
        .trimIndent() + "\n"

    @Test
    fun `a member in a cycle of types does not override itself`() {
        val file = myFixture.configureByText(
            "a.py",
            "class A(B):\n    def run(self): pass\nclass B(A): pass\n",
        )
        assertNull(file.named("run").reference?.resolve())
    }

    @Test
    fun `click on an override goes to the base member`() {
        myFixture.configureByText(
            "a.py",
            "class A:\n    def run(self): pass\nclass B(A):\n    def ru<caret>n(self): pass\n",
        )
        val targets = GotoDeclarationAction.findAllTargetElements(
            project,
            myFixture.editor,
            myFixture.caretOffset,
        )
        assertEquals(
            listOf(0),
            targets.map { it.textOffset - "class A:\n    def ".length },
        )
    }

    @Test
    fun `dunder methods do not override`() {
        setup()
        assertNull(file("impl.py").named("__init__").reference)
        myFixture.checkRename(
            "__repr__",
            "__str__",
            TestFile(
                "a.py",
                "class A:\n    def __repr__(self): return ''\nclass B(A):\n    def <caret>__repr__(self): return "
                + "'b'\n",
            ),
        )
    }

    @Test
    fun `implementations in a cycle of types`() {
        val file = myFixture.configureByText(
            "a.py",
            "class A(B):\n    def run(self): pass\nclass B(A): pass\n",
        )
        assertEquals(
            listOf("class A(B)", "class B(A)"),
            implementations(file.named("A")),
        )
    }

    @Test
    fun `implementations of a class`() {
        val expected = listOf(
            "class Aliased(Base)",
            "class Circle(pkg.shapes.Shape, object, metaclass=type)",
            "class Disc(Ring)",
            "class Qualified(s.Shape)",
            "class Ring(Circle)",
            "class Square(Shape)",
        )
        assertEquals(
            expected,
            implementations(setup().named("Shape")),
        )
    }

    @Test
    fun `implementations of a generic base and a protocol`() {
        val code = """
            from typing import Generic, Protocol, TypeVar
            T = TypeVar("T")
            class Sized(Protocol):
                size: int
                def measure(self) -> int: ...
            class Box(Generic[T]): pass
            class IntBox(Box[int], Sized):
                size: int = 1
                def measure(self) -> int: return 1
            class Other(Generic[Box]): pass
            class Meta(metaclass=Box): pass
            """
            .trimIndent()
        val all = declarations(code)
        assertEquals(
            listOf("class IntBox(Box[int], Sized)"),
            implementations(all.first { it.name == "Box" }),
        )
        assertEquals(
            listOf("class IntBox(Box[int], Sized)"),
            implementations(all.first { it.name == "Sized" }),
        )
        assertEquals(
            listOf("def measure(self) -> int"),
            implementations(all.first { it.name == "measure" }),
        )
        assertEquals(
            listOf("size"),
            implementations(all.first { it.name == "size" }),
        )
        assertEquals(
            "size",
            all.last { it.name == "size" }.reference?.resolve()?.text,
        )
    }

    @Test
    fun `implementations of methods and attributes`() {
        val base = setup()
        assertEquals(
            listOf("Circle", "Disc", "Square"),
            owners(DefinitionsScopedSearch.search(base.named("area")).findAll()),
        )
        listOf(
            "sides",
            "name",
            "unit",
            "make",
            "load",
            "__init__",
        ).forEach { name ->
            assertEquals(
                name,
                listOf("Square"),
                owners(DefinitionsScopedSearch.search(base.named(name)).findAll()),
            )
        }
        assertEquals(
            listOf("Disc"),
            owners(DefinitionsScopedSearch.search(file("impl.py").named("area", 1)).findAll()),
        )
    }

    @Test
    fun `multiple inheritance`() {
        val code = """
            class A:
                def run(self): pass
            class B:
                def run(self): pass
                def stop(self): pass
            class C(A, B):
                def run(self): pass
                def stop(self): pass
            """
            .trimIndent()
        val all = declarations(code)
        val run = all.last { it.name == "run" }
        val targets = (run.reference as PsiPolyVariantReference)
            .multiResolve(false)
            .mapNotNull { it.element }
        assertEquals(listOf("A", "B"), owners(targets))
        assertEquals(
            "B",
            owners(listOfNotNull(
                all.last { it.name == "stop" }.reference?.resolve(),
            )).single(),
        )
        assertEquals(
            listOf("class C(A, B)"),
            implementations(all.first { it.name == "B" }),
        )
    }

    @Test
    fun `override points to the nearest base member`() {
        setup()
        val file = file("impl.py")
        assertEquals(
            "Shape",
            owners(listOfNotNull(
                file.named("area").reference?.resolve(),
            )).single(),
        )
        assertEquals(
            "Circle",
            owners(listOfNotNull(
                file.named("area", 2).reference?.resolve(),
            )).single(),
        )
        listOf("sides", "name", "unit", "make", "load").forEach { name ->
            assertEquals(
                name,
                "pkg/shapes.py",
                file.named(name).reference?.resolve()?.containingFile?.virtualFile?.path?.removePrefix("/src/"),
            )
        }
        assertNull(file.named("area", 3).reference)
        assertNull(file.named("shape").reference)
        assertNull(file.named("Square").reference)
    }

    @Test
    fun `rename from an override renames the chain`() {
        val code = """
            class A:
                def <ref>run(self): pass
            class B(A):
                def <ref>run(self): pass
            class C(B):
                def <caret>run(self): pass
            class D(A):
                def <ref>run(self): pass
            def f(a: A, c: C):
                a.<ref>run()
                c.<ref>run()
            """
            .trimIndent()
        myFixture.checkRename("run", "start", TestFile("a.py", code))
    }

    @Test
    fun `rename from the base renames the overrides`() {
        myFixture.addFileToProject("pkg/__init__.py", "")
        val use = myFixture.addFileToProject(
            "impl.py",
            impl + "Square().area()\nDisc().area()\nSquare.sides\n",
        )
        val base = myFixture.addFileToProject("pkg/shapes.py", shapes)
        myFixture.renameElement(base.named("area"), "surface")
        myFixture.renameElement(base.named("sides"), "edges")
        assertTrue(base.text.contains("def surface(self): ...") && base.text.contains("edges = 0"))
        val expected = impl
            .replace(
                "def area(self): return 0",
                "def kept(self): return 0",
            )
            .replace("area", "surface")
            .replace("sides", "edges")
            .replace(
                "def kept(self): return 0",
                "def area(self): return 0",
            )
        assertEquals(
            expected + "Square().surface()\nDisc().surface()\nSquare.edges\n",
            use.text,
        )
    }

    @Test
    fun `rename of a member of two supertypes renames both`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.py",
                "class A:\n    def <ref>run(self): pass\nclass B:\n    def <ref>run(self): pass\n"
                + "class C(A, B):\n    def <caret>run(self): pass\nclass D(B):\n    def <ref>run(self): pass\n"
                + "def f(b: B):\n    b.<ref>run()\n",
            ),
        )
    }

    @Test
    fun `rename of a property renames its setter`() {
        myFixture.checkRename(
            "run",
            "start",
            TestFile(
                "a.py",
                "class A:\n    @property\n    def <caret>run(self): return 1\n    @<ref>run.setter\n    def "
                + "<ref>run(self, v): pass\nprint(A().<ref>run)\n",
            ),
        )
    }

    /**
     * A member that overrides a library member (a venv): the rename starts from the project's member and leaves the
     * library alone.
     */
    @Test
    fun `rename of an override of a library member keeps the library`() {
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv(
                ProjectRoot("/src/app"),
                listOf(LibraryRoot(
                    "/src/app/.venv/site-packages",
                )),
            ))
        myFixture.addFileToProject("app/pyproject.toml", "")
        val library = myFixture.addFileToProject(
            "app/.venv/site-packages/base.py",
            "class Base:\n    def run(self): pass\n",
        )
        val venv = PsiTestUtil.addProjectLibrary(
            module,
            "venv",
            listOf(library.virtualFile.parent),
            emptyList(),
        )
        try {
            myFixture.addFileToProject(
                "app/main.py",
                "from base import Base\nclass Mine(Base):\n    def run(self): pass\n",
            )
            myFixture.configureFromTempProjectFile("app/main.py")
            myFixture
                .editor
                .caretModel
                .moveToOffset(myFixture.file.text.lastIndexOf("run"))
            myFixture.renameElementAtCaret("start")
            assertEquals(
                "class Base:\n    def run(self): pass\n",
                library.text,
            )
            assertTrue(
                myFixture.file.text,
                "def start(self)" in myFixture.file.text,
            )
        } finally {
            PsiTestUtil.removeLibrary(module, venv)
        }
    }

    @Test
    fun `usages of a base member include its overrides`() {
        val base = setup()
        val usages = ReferencesSearch
            .search(base.named("area"))
            .findAll()
            .map { it.element }
        assertEquals(
            listOf("Circle", "Disc", "Square"),
            owners(usages),
        )
        assertEquals(
            1,
            ReferencesSearch.search(base.named("sides")).findAll().size,
        )
        assertEmpty(ReferencesSearch.search(base.named("__init__")).findAll())
    }

    private fun file(path: String): PsiFile {
        return myFixture.tempPsi(path)
    }

    private fun implementations(element: PsiElement): List<String> {
        return implementations(
            element,
        ) { it.text.substringBefore(':').trim() }
    }

    private fun owners(elements: Collection<PsiElement>): List<String> {
        return elements
            .map { PsiTreeUtil.getParentOfType(it, PyClass::class.java)?.name.orEmpty() }
            .sorted()
    }

    @IgnorableReturnValue
    private fun setup(): PsiFile {
        myFixture.addFileToProject("pkg/__init__.py", "")
        myFixture.addFileToProject("impl.py", impl)
        return myFixture.addFileToProject("pkg/shapes.py", shapes)
    }

    private fun PsiElement.named(
        name: String,
        index: Int = 0,
    ): PyNamedDecl {
        return PsiTreeUtil.findChildrenOfType(this, PyNamedDecl::class.java).filter { it.name == name }[index]
    }
}
