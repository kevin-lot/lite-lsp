package me.kevinlot.lite.python

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv

/** Ctrl/Cmd+Click: what each reference resolves to. */
class PyResolveTest : PyTestCase() {
    fun `test local`() = one("def f():\n    <def>x = 1\n    return <ref>x\n")

    fun `test parameter`() = one("def f(<def>a):\n    return <ref>a\n")

    fun `test global from function`() = one("<def>LIMIT = 3\ndef f():\n    return <ref>LIMIT\n")

    fun `test local assigned later in the function`() = one("def f():\n    g = lambda: <ref>y\n    <def>y = 2\n")

    fun `test name inside a stub file`() = check("lib.pyi" to "class <def>Shape: ...\ndef largest() -> <ref>Shape: ...\n")

    fun `test an empty file has no element`() = listOf("empty.py", "empty.pyi", "pkg/__init__.py").forEach { name ->
        assertEmpty(name, myFixture.addFileToProject(name, "").children.toList())
    }

    fun `test class attribute from the class body`() = one("class A:\n    <def>v = 1\n    w = <ref>v\n")

    fun `test closure variable`() = one("def outer():\n    <def>v = 1\n    def inner():\n        return <ref>v\n")

    fun `test comprehension variable`() = one("xs = [1]\nys = [<ref>x for <def>x in xs]\n")

    fun `test except target`() = one("try:\n    pass\nexcept ValueError as <def>e:\n    print(<ref>e)\n")

    fun `test nearest binding before the use`() = one("x = 1\n<def>x = 2\nprint(<ref>x)\nx = 3\n")

    fun `test nested function`() = one("def outer():\n    def <def>inner(): pass\n    <ref>inner()\n")

    fun `test tuple unpacking`() = one("<def>a, b = 1, 2\nprint(<ref>a)\n")

    fun `test walrus target`() = one("if (<def>n := 3) > 1:\n    print(<ref>n)\n")

    fun `test with target`() = one("with open('f') as <def>f:\n    <ref>f.read()\n")

    fun `test class body not visible in method`() = one("<def>v = 1\nclass A:\n    v = 2\n    def m(self):\n        return <ref>v\n")

    fun `test for target`() = one("for <def>i in range(3):\n    print(<ref>i)\n")

    fun `test lambda parameter`() = one("f = lambda <def>k: <ref>k\n")

    fun `test unresolved`() = unresolved("print(<ref>nope)\n")

    fun `test method via self`() = one("class A:\n    def <def>m(self): pass\n    def n(self):\n        self.<ref>m()\n")

    fun `test instance attribute`() {
        one("class A:\n    def __init__(self):\n        self.<def>size = 1\n    def n(self):\n        return self.<ref>size\n")
    }

    fun `test inherited method`() = one("class B:\n    def <def>m(self): pass\nclass A(B): pass\nA().<ref>m()\n")

    fun `test pep604 union`() = one("class A:\n    <def>x = 1\ndef f(a: A | None):\n    return a.<ref>x\n")

    fun `test list element in for`() = one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    for a in xs:\n        a.<ref>x\n")

    fun `test assigned instance`() = one("class A:\n    def <def>m(self): pass\na = A()\na.<ref>m()\n")

    fun `test class attribute via class`() = one("class A:\n    <def>K = 1\nA.<ref>K\n")

    fun `test dataclass field`() {
        one("from dataclasses import dataclass\n@dataclass\nclass P:\n    <def>x: float\ndef f(p: P):\n    return p.<ref>x\n")
    }

    fun `test classmethod receiver`() = one("class A:\n    <def>K = 1\n    @classmethod\n    def make(cls):\n        return cls.<ref>K\n")

    fun `test cyclic inheritance ends`() = unresolved("class A(B): pass\nclass B(A): pass\nA().<ref>nope\n")

    fun `test generic base class`() = one("class Base:\n    def <def>m(self): pass\nclass Box(Base[int]): pass\nBox().<ref>m()\n")

    fun `test inherited instance attribute`() {
        one("class B:\n    def __init__(self):\n        self.<def>size = 1\nclass A(B): pass\nA().<ref>size\n")
    }

    fun `test inherited through an import`() = check(
        "base.py" to "class Base:\n    def <def>m(self): pass",
        "main.py" to "from base import Base\nclass A(Base): pass\nA().<ref>m()",
    )

    fun `test list comprehension element`() = one("class A:\n    <def>x = 1\nys = [A() for _ in range(3)]\nys[0].<ref>x\n")

    fun `test list literal element`() = one("class A:\n    <def>x = 1\nxs = [A()]\nfor a in xs:\n    a.<ref>x\n")

    fun `test own member wins over the base`() {
        one("class B:\n    def m(self): pass\nclass A(B):\n    def <def>m(self): pass\nA().<ref>m()\n")
    }

    fun `test parenthesized instance`() = one("class A:\n    def <def>m(self): pass\n(A()).<ref>m()\n")

    fun `test second base class`() = one("class B: pass\nclass C:\n    def <def>m(self): pass\nclass A(B, C): pass\nA().<ref>m()\n")

    fun `test self return type`() = one(
        "from typing import Self\nclass A:\n    def <def>m(self): pass\n    def clone(self) -> Self: return self\nA().clone().<ref>m()\n",
    )

    fun `test staticmethod has no receiver`() {
        unresolved("class A:\n    def m(self): pass\n    @staticmethod\n    def f(x):\n        x.<ref>m()\n")
    }

    fun `test typing union`() = one("from typing import Union\nclass A:\n    <def>x = 1\ndef f(a: Union[A, None]):\n    return a.<ref>x\n")

    fun `test untyped call is not inferred`() = unresolved("class A:\n    def m(self): pass\ndef make(): return A()\nmake().<ref>m()\n")

    fun `test with item instance`() = one("class A:\n    def <def>m(self): pass\nwith A() as a:\n    a.<ref>m()\n")

    fun `test import module`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "import pkg.util\npkg.util.<ref>helper()")

    fun `test from import`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "from pkg.util import helper\n<ref>helper()")

    fun `test import alias`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "from pkg.util import helper as h\n<ref>h()")

    fun `test import segment`() = resolve.toFile("pkg/util.py", "pkg/util.py" to "x = 1", "main.py" to "from pkg.<ref>util import x")

    fun `test relative import`() = check("pkg/a.py" to "class <def>A: pass", "pkg/b.py" to "from .a import A\n<ref>A()")

    fun `test package init reexport`() = check(
        "pkg/__init__.py" to "from .impl import Thing",
        "pkg/impl.py" to "class <def>Thing: pass",
        "main.py" to "from pkg import Thing\n<ref>Thing()",
    )

    fun `test star import`() = check("pkg/util.py" to "def <def>tool(): pass", "main.py" to "from pkg.util import *\n<ref>tool()")

    fun `test src layout`() = check(
        "proj/pyproject.toml" to "",
        "proj/src/lib/core.py" to "def <def>run(): pass",
        "proj/app.py" to "from lib.core import run\n<ref>run()",
    )

    fun `test from package import module`() = check(
        "pkg/util.py" to "def <def>helper(): pass",
        "main.py" to "from pkg import util\nutil.<ref>helper()",
    )

    fun `test function level import`() = check(
        "pkg/util.py" to "def <def>helper(): pass",
        "main.py" to "def f():\n    from pkg.util import helper\n    <ref>helper()",
    )

    fun `test import binds the top package`() = resolve.toFile(
        "pkg/__init__.py",
        "pkg/__init__.py" to "",
        "pkg/util.py" to "x = 1",
        "main.py" to "import pkg.util\n<ref>pkg.util.x",
    )

    fun `test import roots are the project and its src folder`() {
        myFixture.addFileToProject("lib/setup.py", "")
        myFixture.addFileToProject("lib/src/shapes/__init__.py", "")
        val file = myFixture.addFileToProject("lib/tests/test_shapes.py", "").virtualFile
        val envs = PyEnvironments.getInstance(project)
        assertEquals("/src/lib", envs.projectRoot(file))
        assertEquals(listOf("/src/lib", "/src/lib/src"), envs.rootsFor(file))
        assertEmpty(envs.rootsFor(null))
    }

    fun `test module alias`() = check("pkg/util.py" to "def <def>helper(): pass", "main.py" to "import pkg.util as u\nu.<ref>helper()")

    fun `test parent relative import`() = check("pkg/a.py" to "class <def>A: pass", "pkg/sub/c.py" to "from ..a import A\n<ref>A()")

    fun `test project sources win over site packages`() {
        PyEnvironments
            .getInstance(
                project,
            )
            .setForTests(PyProjectEnv("/src/first", listOf("/src/first"), listOf("/src/first/.venv/site-packages")))
        check(
            "first/pyproject.toml" to "",
            "first/.venv/site-packages/shapes.py" to "def area(): pass",
            "first/shapes.py" to "def <def>area(): pass",
            "first/main.py" to "from shapes import area\n<ref>area()",
        )
    }

    fun `test relative import of a sibling module`() = check("pkg/a.py" to "<def>x = 1", "pkg/b.py" to "from . import a\na.<ref>x")

    fun `test site packages of the environment`() {
        PyEnvironments
            .getInstance(
                project,
            )
            .setForTests(PyProjectEnv("/src/app", listOf("/src/app"), listOf("/src/app/.venv/site-packages")))
        check(
            "app/pyproject.toml" to "",
            "app/.venv/site-packages/shapes/__init__.py" to "def <def>area(): pass",
            "app/main.py" to "from shapes import area\n<ref>area()",
        )
        assertTrue("/src/app/.venv/site-packages" in PyEnvironments.getInstance(project).libraryRoots())
    }

    fun `test star import through the package init`() = check(
        "pkg/__init__.py" to "from .impl import *",
        "pkg/impl.py" to "def <def>tool(): pass",
        "main.py" to "from pkg import tool\n<ref>tool()",
    )

    fun `test cyclic star imports end`() = resolve.none(
        "a.py" to "from b import *",
        "b.py" to "from a import *",
        "main.py" to "import a\na.<ref>nope",
    )

    fun `test cyclic from imports end`() = check(
        "a.py" to "from b import x",
        "b.py" to "from a import <def>x",
        "main.py" to "import a\na.<ref>x",
    )

    fun `test src layout created later`() {
        myFixture.addFileToProject("proj/pyproject.toml", "")
        val app = myFixture.addFileToProject("proj/app.py", "from lib.core import run\nrun()")

        fun target(): List<PsiElement> {
            return (app.findReferenceAt(app.text.lastIndexOf("run")) as PsiPolyVariantReference).multiResolve(false).mapNotNull {
                it.element
            }
        }
        assertFalse(target().any { it is PyFunction })
        myFixture.addFileToProject("proj/src/lib/core.py", "def run(): pass")
        assertTrue(target().any { it is PyFunction })
    }

    fun `test annotated parameter`() = one("class A:\n    def <def>m(self): pass\ndef f(a: A):\n    a.<ref>m()\n")

    fun `test optional annotation`() {
        one("from typing import Optional\nclass A:\n    <def>x = 1\ndef f(a: Optional[A]):\n    return a.<ref>x\n")
    }

    fun `test return annotation chain`() {
        one("class B:\n    def <def>done(self): pass\nclass A:\n    def next(self) -> 'B': return B()\nA().next().<ref>done()\n")
    }

    fun `test annotated self attribute`() = one(
        "class A:\n    <def>x = 1\nclass R:\n    def __init__(self):\n        self.items: list[A] = []\n    def f(self):\n        for a in self.items:\n            a.<ref>x\n",
    )

    fun `test annotated class attribute`() {
        one("class B:\n    def <def>done(self): pass\nclass A:\n    b: B\n    def f(self):\n        self.b.<ref>done()\n")
    }

    fun `test function return annotation`() = one("class A:\n    def <def>m(self): pass\ndef make() -> A: return A()\nmake().<ref>m()\n")

    fun `test subscript of an annotated list`() = one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    return xs[0].<ref>x\n")
}
