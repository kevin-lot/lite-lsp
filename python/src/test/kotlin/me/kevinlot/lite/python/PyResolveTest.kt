package me.kevinlot.lite.python

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Ctrl/Cmd+Click: what each reference resolves to. */
@RunWith(JUnit4::class)
class PyResolveTest : PyTestCase() {
    @Test
    fun `an empty file has no element`() {
        listOf("empty.py", "empty.pyi", "pkg/__init__.py").forEach { name ->
            assertEmpty(name, myFixture.addFileToProject(name, "").children.toList())
        }
    }

    @Test
    fun `annotated class attribute`() {
        one("class B:\n    def <def>done(self): pass\nclass A:\n    b: B\n    def f(self):\n        self.b.<ref>done()\n")
    }

    @Test
    fun `annotated parameter`() = one("class A:\n    def <def>m(self): pass\ndef f(a: A):\n    a.<ref>m()\n")

    @Test
    fun `annotated self attribute`() {
        one(
            "class A:\n    <def>x = 1\nclass R:\n    def __init__(self):\n        self.items: list[A] = []\n    def f(self):\n        "
            + "for a in self.items:\n            a.<ref>x\n",
        )
    }

    @Test
    fun `assigned instance`() = one("class A:\n    def <def>m(self): pass\na = A()\na.<ref>m()\n")

    @Test
    fun `class attribute from the class body`() = one("class A:\n    <def>v = 1\n    w = <ref>v\n")

    @Test
    fun `class attribute via class`() = one("class A:\n    <def>K = 1\nA.<ref>K\n")

    @Test
    fun `class body not visible in method`() = one("<def>v = 1\nclass A:\n    v = 2\n    def m(self):\n        return <ref>v\n")

    @Test
    fun `classmethod receiver`() = one("class A:\n    <def>K = 1\n    @classmethod\n    def make(cls):\n        return cls.<ref>K\n")

    @Test
    fun `closure variable`() = one("def outer():\n    <def>v = 1\n    def inner():\n        return <ref>v\n")

    @Test
    fun `comprehension variable`() = one("xs = [1]\nys = [<ref>x for <def>x in xs]\n")

    @Test
    fun `cyclic from imports end`() {
        check("a.py" to "from b import x", "b.py" to "from a import <def>x", "main.py" to "import a\na.<ref>x")
    }

    @Test
    fun `cyclic inheritance ends`() = unresolved("class A(B): pass\nclass B(A): pass\nA().<ref>nope\n")

    @Test
    fun `cyclic star imports end`() {
        resolve.none("a.py" to "from b import *", "b.py" to "from a import *", "main.py" to "import a\na.<ref>nope")
    }

    @Test
    fun `dataclass field`() {
        one("from dataclasses import dataclass\n@dataclass\nclass P:\n    <def>x: float\ndef f(p: P):\n    return p.<ref>x\n")
    }

    @Test
    fun `except target`() = one("try:\n    pass\nexcept ValueError as <def>e:\n    print(<ref>e)\n")

    @Test
    fun `for target`() = one("for <def>i in range(3):\n    print(<ref>i)\n")

    @Test
    fun `from import`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "from pkg.util import helper\n<ref>helper()")

    @Test
    fun `from package import module`() {
        check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "from pkg import util\nutil.<ref>helper()")
    }

    @Test
    fun `function level import`() {
        check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "def f():\n    from pkg.util import helper\n    <ref>helper()")
    }

    @Test
    fun `function return annotation`() = one("class A:\n    def <def>m(self): pass\ndef make() -> A: return A()\nmake().<ref>m()\n")

    @Test
    fun `generic base class`() = one("class Base:\n    def <def>m(self): pass\nclass Box(Base[int]): pass\nBox().<ref>m()\n")

    @Test
    fun `global from function`() = one("<def>LIMIT = 3\ndef f():\n    return <ref>LIMIT\n")

    @Test
    fun `import alias`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "from pkg.util import helper as h\n<ref>h()")

    @Test
    fun `import binds the top package`() {
        resolve.toFile(
            "pkg/__init__.py",
            "pkg/__init__.py" to "",
            "pkg/util.py" to "x = 1",
            "main.py" to "import pkg.util\n<ref>pkg.util.x",
        )
    }

    @Test
    fun `import module`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "import pkg.util\npkg.util.<ref>helper()")

    @Test
    fun `import roots are the project and its src folder`() {
        myFixture.addFileToProject("lib/setup.py", "")
        myFixture.addFileToProject("lib/src/shapes/__init__.py", "")
        val file = myFixture
            .addFileToProject("lib/tests/test_shapes.py", "")
            .virtualFile
        val envs = PyEnvironments.getInstance(project)
        assertEquals("/src/lib", envs.projectRoot(file))
        assertEquals(listOf("/src/lib", "/src/lib/src"), envs.rootsFor(file))
        assertEmpty(envs.rootsFor(null))
    }

    @Test
    fun `import segment`() = resolve.toFile("pkg/util.py", "pkg/util.py" to "x = 1", "main.py" to "from pkg.<ref>util import x")

    @Test
    fun `inherited instance attribute`() {
        one("class B:\n    def __init__(self):\n        self.<def>size = 1\nclass A(B): pass\nA().<ref>size\n")
    }

    @Test
    fun `inherited method`() = one("class B:\n    def <def>m(self): pass\nclass A(B): pass\nA().<ref>m()\n")

    @Test
    fun `inherited through an import`() {
        check(
            "base.py" to "class Base:\n    def <def>m(self): pass",
            "main.py" to "from base import Base\nclass A(Base): pass\nA().<ref>m()",
        )
    }

    @Test
    fun `instance attribute`() {
        one("class A:\n    def __init__(self):\n        self.<def>size = 1\n    def n(self):\n        return self.<ref>size\n")
    }

    @Test
    fun `lambda parameter`() = one("f = lambda <def>k: <ref>k\n")

    @Test
    fun `list comprehension element`() = one("class A:\n    <def>x = 1\nys = [A() for _ in range(3)]\nys[0].<ref>x\n")

    @Test
    fun `list element in for`() = one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    for a in xs:\n        a.<ref>x\n")

    @Test
    fun `list literal element`() = one("class A:\n    <def>x = 1\nxs = [A()]\nfor a in xs:\n    a.<ref>x\n")

    @Test
    fun `local`() = one("def f():\n    <def>x = 1\n    return <ref>x\n")

    @Test
    fun `local assigned later in the function`() = one("def f():\n    g = lambda: <ref>y\n    <def>y = 2\n")

    @Test
    fun `method via self`() = one("class A:\n    def <def>m(self): pass\n    def n(self):\n        self.<ref>m()\n")

    @Test
    fun `module alias`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "import pkg.util as u\nu.<ref>helper()")

    @Test
    fun `name inside a stub file`() = check("lib.pyi" to "class <def>Shape: ...\ndef largest() -> <ref>Shape: ...\n")

    @Test
    fun `nearest binding before the use`() = one("x = 1\n<def>x = 2\nprint(<ref>x)\nx = 3\n")

    @Test
    fun `nested function`() = one("def outer():\n    def <def>inner(): pass\n    <ref>inner()\n")

    @Test
    fun `optional annotation`() {
        one("from typing import Optional\nclass A:\n    <def>x = 1\ndef f(a: Optional[A]):\n    return a.<ref>x\n")
    }

    @Test
    fun `own member wins over the base`() {
        one("class B:\n    def m(self): pass\nclass A(B):\n    def <def>m(self): pass\nA().<ref>m()\n")
    }

    @Test
    fun `package init reexport`() {
        check(
            "pkg/__init__.py" to "from .impl import Thing",
            "pkg/impl.py" to "class <def>Thing: pass",
            "main.py" to "from pkg import Thing\n<ref>Thing()",
        )
    }

    @Test
    fun `parameter`() = one("def f(<def>a):\n    return <ref>a\n")

    @Test
    fun `parent relative import`() = check("pkg/a.py" to "class <def>A: pass", "pkg/sub/c.py" to "from ..a import A\n<ref>A()")

    @Test
    fun `parenthesized instance`() = one("class A:\n    def <def>m(self): pass\n(A()).<ref>m()\n")

    @Test
    fun `pep604 union`() = one("class A:\n    <def>x = 1\ndef f(a: A | None):\n    return a.<ref>x\n")

    @Test
    fun `project sources win over site packages`() {
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv("/src/first", listOf("/src/first/.venv/site-packages")))
        check(
            "first/pyproject.toml" to "",
            "first/.venv/site-packages/shapes.py" to "def area(): pass",
            "first/shapes.py" to "def <def>area(): pass",
            "first/main.py" to "from shapes import area\n<ref>area()",
        )
    }

    @Test
    fun `relative import`() = check("pkg/a.py" to "class <def>A: pass", "pkg/b.py" to "from .a import A\n<ref>A()")

    @Test
    fun `relative import of a sibling module`() = check("pkg/a.py" to "<def>x = 1", "pkg/b.py" to "from . import a\na.<ref>x")

    @Test
    fun `return annotation chain`() {
        one("class B:\n    def <def>done(self): pass\nclass A:\n    def next(self) -> 'B': return B()\nA().next().<ref>done()\n")
    }

    @Test
    fun `second base class`() = one("class B: pass\nclass C:\n    def <def>m(self): pass\nclass A(B, C): pass\nA().<ref>m()\n")

    @Test
    fun `self return type`() {
        one(
            "from typing import Self\nclass A:\n    def <def>m(self): pass\n    def clone(self) -> Self: return self\n"
            + "A().clone().<ref>m()\n",
        )
    }

    @Test
    fun `site packages of the environment`() {
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv("/src/app", listOf("/src/app/.venv/site-packages")))
        check(
            "app/pyproject.toml" to "",
            "app/.venv/site-packages/shapes/__init__.py" to "def <def>area(): pass",
            "app/main.py" to "from shapes import area\n<ref>area()",
        )
        assertTrue("/src/app/.venv/site-packages" in PyEnvironments.getInstance(project).libraryPaths())
    }

    @Test
    fun `src layout`() {
        check(
            "proj/pyproject.toml" to "",
            "proj/src/lib/core.py" to "def <def>run(): pass",
            "proj/app.py" to "from lib.core import run\n<ref>run()",
        )
    }

    /** The environment of the project loaded before its `src/` was made: its source roots are not kept. */
    @Test
    fun `src layout created after the load`() {
        myFixture.addFileToProject("later/pyproject.toml", "")
        val app = myFixture.addFileToProject("later/app.py", "from lib.core import run\nrun()")
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv("/src/later", emptyList()))

        fun target(): List<PsiElement> {
            return (app.findReferenceAt(app.text.lastIndexOf("run")) as PsiPolyVariantReference)
                .multiResolve(false)
                .mapNotNull { it.element }
        }
        assertFalse(target().any { it is PyFunction })
        myFixture.addFileToProject("later/src/lib/core.py", "def run(): pass")
        assertTrue(target().any { it is PyFunction })
    }

    @Test
    fun `src layout created later`() {
        myFixture.addFileToProject("proj/pyproject.toml", "")
        val app = myFixture.addFileToProject("proj/app.py", "from lib.core import run\nrun()")

        fun target(): List<PsiElement> {
            return (app.findReferenceAt(app.text.lastIndexOf("run")) as PsiPolyVariantReference)
                .multiResolve(false)
                .mapNotNull { it.element }
        }
        assertFalse(target().any { it is PyFunction })
        myFixture.addFileToProject("proj/src/lib/core.py", "def run(): pass")
        assertTrue(target().any { it is PyFunction })
    }

    @Test
    fun `star import`() = check("pkg/util.py" to "def <def>tool(): pass", "main.py" to "from pkg.util import *\n<ref>tool()")

    @Test
    fun `star import through the package init`() {
        check(
            "pkg/__init__.py" to "from .impl import *",
            "pkg/impl.py" to "def <def>tool(): pass",
            "main.py" to "from pkg import tool\n<ref>tool()",
        )
    }

    @Test
    fun `staticmethod has no receiver`() {
        unresolved("class A:\n    def m(self): pass\n    @staticmethod\n    def f(x):\n        x.<ref>m()\n")
    }

    @Test
    fun `subscript of an annotated list`() = one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    return xs[0].<ref>x\n")

    @Test
    fun `tuple unpacking`() = one("<def>a, b = 1, 2\nprint(<ref>a)\n")

    @Test
    fun `type alias`() = one("type <def>Shapes = list[int]\ndef f(x: <ref>Shapes): pass\n")

    @Test
    fun `typing union`() = one("from typing import Union\nclass A:\n    <def>x = 1\ndef f(a: Union[A, None]):\n    return a.<ref>x\n")

    @Test
    fun `unresolved`() = unresolved("print(<ref>nope)\n")

    @Test
    fun `untyped call is not inferred`() = unresolved("class A:\n    def m(self): pass\ndef make(): return A()\nmake().<ref>m()\n")

    @Test
    fun `walrus target`() = one("if (<def>n := 3) > 1:\n    print(<ref>n)\n")

    @Test
    fun `with item instance`() = one("class A:\n    def <def>m(self): pass\nwith A() as a:\n    a.<ref>m()\n")

    @Test
    fun `with target`() = one("with open('f') as <def>f:\n    <ref>f.read()\n")
}
