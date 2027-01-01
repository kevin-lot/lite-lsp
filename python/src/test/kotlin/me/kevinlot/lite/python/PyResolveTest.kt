package me.kevinlot.lite.python

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LongChain
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.targetsAt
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
        listOf(
            "empty.py",
            "empty.pyi",
            "pkg/__init__.py",
        ).forEach { name ->
            assertEmpty(
                name,
                myFixture.addFileToProject(name, "").children.toList(),
            )
        }
    }

    @Test
    fun `annotated class attribute`() {
        one(
            "class B:\n    def <def>done(self): pass\nclass A:\n    b: B\n    def f(self):\n        "
            + "self.b.<ref>done()\n",
        )
    }

    @Test
    fun `annotated parameter`() {
        one("class A:\n    def <def>m(self): pass\ndef f(a: A):\n    a.<ref>m()\n")
    }

    @Test
    fun `annotated self attribute`() {
        one(
            "class A:\n    <def>x = 1\nclass R:\n    def __init__(self):\n        self.items: list[A] = []\n    def "
            + "f(self):\n        "
            + "for a in self.items:\n            a.<ref>x\n",
        )
    }

    @Test
    fun `assigned instance`() {
        one("class A:\n    def <def>m(self): pass\na = A()\na.<ref>m()\n")
    }

    @Test
    fun `class attribute from the class body`() {
        one("class A:\n    <def>v = 1\n    w = <ref>v\n")
    }

    @Test
    fun `class attribute in a decorator`() {
        one("class A:\n    <def>K = 1\n    @deco(<ref>K)\n    def m(self): pass\n")
    }

    @Test
    fun `class attribute in a default value`() {
        one("class A:\n    <def>K = 1\n    def m(self, n=<ref>K): pass\n")
    }

    @Test
    fun `class attribute via class`() {
        one("class A:\n    <def>K = 1\nA.<ref>K\n")
    }

    @Test
    fun `class body not visible in method`() {
        one("<def>v = 1\nclass A:\n    v = 2\n    def m(self):\n        return <ref>v\n")
    }

    @Test
    fun `classmethod receiver`() {
        one("class A:\n    <def>K = 1\n    @classmethod\n    def make(cls):\n        return cls.<ref>K\n")
    }

    @Test
    fun `closure variable`() {
        one("def outer():\n    <def>v = 1\n    def inner():\n        return <ref>v\n")
    }

    @Test
    fun `comprehension variable`() {
        one("xs = [1]\nys = [<ref>x for <def>x in xs]\n")
    }

    @Test
    fun `cyclic from imports end`() {
        check(
            TestFile("a.py", "from b import x"),
            TestFile("b.py", "from a import <def>x"),
            TestFile("main.py", "import a\na.<ref>x"),
        )
    }

    @Test
    fun `cyclic inheritance ends`() {
        unresolved("class A(B): pass\nclass B(A): pass\nA().<ref>nope\n")
    }

    @Test
    fun `cyclic star imports end`() {
        resolve.none(
            TestFile("a.py", "from b import *"),
            TestFile("b.py", "from a import *"),
            TestFile("main.py", "import a\na.<ref>nope"),
        )
    }

    @Test
    fun `dataclass field`() {
        one(
            "from dataclasses import dataclass\n@dataclass\nclass P:\n    <def>x: float\ndef f(p: P):\n    return "
            + "p.<ref>x\n",
        )
    }

    @Test
    fun `decorator with the name of a class attribute of its class`() {
        one("<def>wrap = 1\n@<ref>wrap\nclass A:\n    wrap = 2\n")
    }

    @Test
    fun `each name of a long chain`() {
        LongChain(
            myFixture,
            TestFile(
                "a.py",
                "class A:\n    def b(self) -> 'A':\n        return self\na = A()\na",
            ),
            "\n",
        ).check(".b()")
    }

    @Test
    fun `except target`() {
        one("try:\n    pass\nexcept ValueError as <def>e:\n    print(<ref>e)\n")
    }

    @Test
    fun `for target`() {
        one("for <def>i in range(3):\n    print(<ref>i)\n")
    }

    @Test
    fun `from import`() {
        check(
            TestFile("pkg/util.py", "def <def>helper(): pass"),
            TestFile(
                "main.py",
                "from pkg.util import helper\n<ref>helper()",
            ),
        )
    }

    @Test
    fun `from package import module`() {
        check(
            TestFile("pkg/util.py", "def <def>helper(): pass"),
            TestFile(
                "main.py",
                "from pkg import util\nutil.<ref>helper()",
            ),
        )
    }

    @Test
    fun `function level import`() {
        check(
            TestFile("pkg/util.py", "def <def>helper(): pass"),
            TestFile(
                "main.py",
                "def f():\n    from pkg.util import helper\n    <ref>helper()",
            ),
        )
    }

    @Test
    fun `function return annotation`() {
        one("class A:\n    def <def>m(self): pass\ndef make() -> A: return A()\nmake().<ref>m()\n")
    }

    @Test
    fun `generic base class`() {
        one("class Base:\n    def <def>m(self): pass\nclass Box(Base[int]): pass\nBox().<ref>m()\n")
    }

    @Test
    fun `global from function`() {
        one("<def>LIMIT = 3\ndef f():\n    return <ref>LIMIT\n")
    }

    @Test
    fun `import alias`() {
        check(
            TestFile("pkg/util.py", "def <def>helper(): pass"),
            TestFile(
                "main.py",
                "from pkg.util import helper as h\n<ref>h()",
            ),
        )
    }

    @Test
    fun `import binds the top package`() {
        resolve.toFile(
            "pkg/__init__.py",
            TestFile("pkg/__init__.py", ""),
            TestFile("pkg/util.py", "x = 1"),
            TestFile(
                "main.py",
                "import pkg.util\n<ref>pkg.util.x",
            ),
        )
    }

    @Test
    fun `import module`() {
        check(
            TestFile("pkg/util.py", "def <def>helper(): pass"),
            TestFile(
                "main.py",
                "import pkg.util\npkg.util.<ref>helper()",
            ),
        )
    }

    @Test
    fun `import roots are the project and its src folder`() {
        myFixture.addFileToProject("lib/setup.py", "")
        myFixture.addFileToProject("lib/src/shapes/__init__.py", "")
        val file = myFixture
            .addFileToProject("lib/tests/test_shapes.py", "")
            .virtualFile
        val envs = PyEnvironments.getInstance(project)
        assertEquals(
            ProjectRoot("/src/lib"),
            envs.projectRoot(file),
        )
        assertEquals(
            listOf(
                FilePath("/src/lib"),
                FilePath("/src/lib/src"),
            ),
            envs.rootsFor(file),
        )
        assertEmpty(envs.rootsFor(null))
    }

    @Test
    fun `import segment`() {
        resolve.toFile(
            "pkg/util.py",
            TestFile("pkg/util.py", "x = 1"),
            TestFile("main.py", "from pkg.<ref>util import x"),
        )
    }

    @Test
    fun `inherited instance attribute`() {
        one("class B:\n    def __init__(self):\n        self.<def>size = 1\nclass A(B): pass\nA().<ref>size\n")
    }

    @Test
    fun `inherited method`() {
        one("class B:\n    def <def>m(self): pass\nclass A(B): pass\nA().<ref>m()\n")
    }

    @Test
    fun `inherited through an import`() {
        check(
            TestFile(
                "base.py",
                "class Base:\n    def <def>m(self): pass",
            ),
            TestFile(
                "main.py",
                "from base import Base\nclass A(Base): pass\nA().<ref>m()",
            ),
        )
    }

    @Test
    fun `instance attribute`() {
        one(
            "class A:\n    def __init__(self):\n        self.<def>size = 1\n    def n(self):\n        return "
            + "self.<ref>size\n",
        )
    }

    @Test
    fun `lambda parameter`() {
        one("f = lambda <def>k: <ref>k\n")
    }

    @Test
    fun `list comprehension element`() {
        one("class A:\n    <def>x = 1\nys = [A() for _ in range(3)]\nys[0].<ref>x\n")
    }

    @Test
    fun `list element in for`() {
        one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    for a in xs:\n        a.<ref>x\n")
    }

    @Test
    fun `list literal element`() {
        one("class A:\n    <def>x = 1\nxs = [A()]\nfor a in xs:\n    a.<ref>x\n")
    }

    @Test
    fun `local`() {
        one("def f():\n    <def>x = 1\n    return <ref>x\n")
    }

    @Test
    fun `local assigned later in the function`() {
        one("def f():\n    g = lambda: <ref>y\n    <def>y = 2\n")
    }

    @Test
    fun `method via self`() {
        one("class A:\n    def <def>m(self): pass\n    def n(self):\n        self.<ref>m()\n")
    }

    @Test
    fun `module alias`() {
        check(
            TestFile("pkg/util.py", "def <def>helper(): pass"),
            TestFile(
                "main.py",
                "import pkg.util as u\nu.<ref>helper()",
            ),
        )
    }

    @Test
    fun `name inside a stub file`() {
        check(TestFile(
            "lib.pyi",
            "class <def>Shape: ...\ndef largest() -> <ref>Shape: ...\n",
        ))
    }

    @Test
    fun `nearest binding before the use`() {
        one("x = 1\n<def>x = 2\nprint(<ref>x)\nx = 3\n")
    }

    @Test
    fun `nested function`() {
        one("def outer():\n    def <def>inner(): pass\n    <ref>inner()\n")
    }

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
            TestFile(
                "pkg/__init__.py",
                "from .impl import Thing",
            ),
            TestFile("pkg/impl.py", "class <def>Thing: pass"),
            TestFile(
                "main.py",
                "from pkg import Thing\n<ref>Thing()",
            ),
        )
    }

    @Test
    fun `parameter`() {
        one("def f(<def>a):\n    return <ref>a\n")
    }

    @Test
    fun `parent relative import`() {
        check(
            TestFile("pkg/a.py", "class <def>A: pass"),
            TestFile(
                "pkg/sub/c.py",
                "from ..a import A\n<ref>A()",
            ),
        )
    }

    @Test
    fun `parenthesized instance`() {
        one("class A:\n    def <def>m(self): pass\n(A()).<ref>m()\n")
    }

    @Test
    fun `pep604 union`() {
        one("class A:\n    <def>x = 1\ndef f(a: A | None):\n    return a.<ref>x\n")
    }

    @Test
    fun `project sources win over site packages`() {
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv(
                ProjectRoot("/src/first"),
                listOf(LibraryRoot(
                    "/src/first/.venv/site-packages",
                )),
            ))
        check(
            TestFile("first/pyproject.toml", ""),
            TestFile(
                "first/.venv/site-packages/shapes.py",
                "def area(): pass",
            ),
            TestFile(
                "first/shapes.py",
                "def <def>area(): pass",
            ),
            TestFile(
                "first/main.py",
                "from shapes import area\n<ref>area()",
            ),
        )
    }

    @Test
    fun `relative import`() {
        check(
            TestFile("pkg/a.py", "class <def>A: pass"),
            TestFile("pkg/b.py", "from .a import A\n<ref>A()"),
        )
    }

    @Test
    fun `relative import of a sibling module`() {
        check(
            TestFile("pkg/a.py", "<def>x = 1"),
            TestFile("pkg/b.py", "from . import a\na.<ref>x"),
        )
    }

    @Test
    fun `return annotation chain`() {
        one(
            "class B:\n    def <def>done(self): pass\nclass A:\n    def next(self) -> 'B': return B()\n"
            + "A().next().<ref>done()\n",
        )
    }

    @Test
    fun `second base class`() {
        one("class B: pass\nclass C:\n    def <def>m(self): pass\nclass A(B, C): pass\nA().<ref>m()\n")
    }

    @Test
    fun `self return type`() {
        one(
            "from typing import Self\nclass A:\n    def <def>m(self): pass\n    def clone(self) -> Self: return "
            + "self\n"
            + "A().clone().<ref>m()\n",
        )
    }

    @Test
    fun `setter of a property`() {
        one(
            "class A:\n    @property\n    def <def>run(self): return 1\n    @<ref>run.setter\n    def run(self, v): "
            + "pass\n",
        )
    }

    @Test
    fun `site packages of the environment`() {
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv(
                ProjectRoot("/src/app"),
                listOf(LibraryRoot(
                    "/src/app/.venv/site-packages",
                )),
            ))
        check(
            TestFile("app/pyproject.toml", ""),
            TestFile(
                "app/.venv/site-packages/shapes/__init__.py",
                "def <def>area(): pass",
            ),
            TestFile(
                "app/main.py",
                "from shapes import area\n<ref>area()",
            ),
        )
        assertTrue(LibraryRoot("/src/app/.venv/site-packages") in PyEnvironments.getInstance(project).libraryPaths())
    }

    @Test
    fun `src layout`() {
        check(
            TestFile("proj/pyproject.toml", ""),
            TestFile(
                "proj/src/lib/core.py",
                "def <def>run(): pass",
            ),
            TestFile(
                "proj/app.py",
                "from lib.core import run\n<ref>run()",
            ),
        )
    }

    /** The environment of the project loaded before its `src/` was made: its source roots are not kept. */
    @Test
    fun `src layout created after the load`() {
        myFixture.addFileToProject("later/pyproject.toml", "")
        val app = myFixture.addFileToProject(
            "later/app.py",
            "from lib.core import run\nrun()",
        )
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv(
                ProjectRoot("/src/later"),
                emptyList(),
            ))

        fun target(): List<PsiElement> {
            return targetsAt(app, app.text.lastIndexOf("run"))
        }
        assertFalse(target().any { it is PyFunction })
        myFixture.addFileToProject(
            "later/src/lib/core.py",
            "def run(): pass",
        )
        assertTrue(target().any { it is PyFunction })
    }

    @Test
    fun `src layout created later`() {
        myFixture.addFileToProject("proj/pyproject.toml", "")
        val app = myFixture.addFileToProject(
            "proj/app.py",
            "from lib.core import run\nrun()",
        )

        fun target(): List<PsiElement> {
            return targetsAt(app, app.text.lastIndexOf("run"))
        }
        assertFalse(target().any { it is PyFunction })
        myFixture.addFileToProject(
            "proj/src/lib/core.py",
            "def run(): pass",
        )
        assertTrue(target().any { it is PyFunction })
    }

    @Test
    fun `star import`() {
        check(
            TestFile("pkg/util.py", "def <def>tool(): pass"),
            TestFile(
                "main.py",
                "from pkg.util import *\n<ref>tool()",
            ),
        )
    }

    @Test
    fun `star import through the package init`() {
        check(
            TestFile("pkg/__init__.py", "from .impl import *"),
            TestFile("pkg/impl.py", "def <def>tool(): pass"),
            TestFile(
                "main.py",
                "from pkg import tool\n<ref>tool()",
            ),
        )
    }

    @Test
    fun `staticmethod has no receiver`() {
        unresolved("class A:\n    def m(self): pass\n    @staticmethod\n    def f(x):\n        x.<ref>m()\n")
    }

    @Test
    fun `subscript of an annotated list`() {
        one("class A:\n    <def>x = 1\ndef f(xs: list[A]):\n    return xs[0].<ref>x\n")
    }

    @Test
    fun `tuple unpacking`() {
        one("<def>a, b = 1, 2\nprint(<ref>a)\n")
    }

    @Test
    fun `type alias`() {
        one("type <def>Shapes = list[int]\ndef f(x: <ref>Shapes): pass\n")
    }

    @Test
    fun `typing union`() {
        one("from typing import Union\nclass A:\n    <def>x = 1\ndef f(a: Union[A, None]):\n    return a.<ref>x\n")
    }

    @Test
    fun `unresolved`() {
        unresolved("print(<ref>nope)\n")
    }

    @Test
    fun `untyped call is not inferred`() {
        unresolved("class A:\n    def m(self): pass\ndef make(): return A()\nmake().<ref>m()\n")
    }

    @Test
    fun `walrus target`() {
        one("if (<def>n := 3) > 1:\n    print(<ref>n)\n")
    }

    @Test
    fun `with item instance`() {
        one("class A:\n    def <def>m(self): pass\nwith A() as a:\n    a.<ref>m()\n")
    }

    @Test
    fun `with target`() {
        one("with open('f') as <def>f:\n    <ref>f.read()\n")
    }
}
