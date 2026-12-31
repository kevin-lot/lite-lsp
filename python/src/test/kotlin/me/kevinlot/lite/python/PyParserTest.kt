package me.kevinlot.lite.python

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.cpuTime
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyImportElement
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.psi.PyTarget
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class PyParserTest : PyTestCase() {
    @Test
    fun `a broken line does not hide the next ones`() {
        val file = broken(
            "def f(a, b:\n    x = (1,\n\nclass B:\n    def g(self): return )\n    y = 2\n\nz = [\nimport a\ndef "
            + "h(): pass\n",
        )
        assertEquals(
            "[f, B, g, h]",
            functionsAndClasses(file),
        )
        assertEquals(
            "[f, a, b, B, g, self, y, z, a, h]",
            names(file),
        )
    }

    @Test
    fun `an underscore is a wildcard only when it stands alone`() {
        assertEquals(
            "[a]",
            names(parses(
                "match x:\n case _.RED | _(a): pass\n case [_, *_]: pass\n case _: pass\n",
            )),
        )
    }

    @Test
    fun `an unfinished header does not take the next line`() {
        listOf(
            "class A",
            "def f",
            "from a import",
            "@a",
        ).forEach {
            val file = broken("$it\n(b).c = 1\nd = 1\n")
            assertEquals(
                it,
                2,
                PsiTreeUtil.findChildrenOfType(file, PyTarget::class.java).size,
            )
            assertEquals(
                it,
                0,
                PsiTreeUtil.findChildrenOfType(file, PyImportElement::class.java).size,
            )
        }
        assertEquals(
            "[f]",
            names(parses("@a\nasync def f(): pass\n")),
        )
    }

    @Test
    fun `an unfinished line does not take the next one`() {
        val file = broken("from a\nimport os\nfor x\nin_ = 1\n")
        val imports = PsiTreeUtil.findChildrenOfType(file, PyImportElement::class.java)
        assertEquals(
            listOf("IMPORT_STATEMENT"),
            imports.map { it.parent.node.elementType.toString() },
        )
        assertEquals("[os, x, in_]", names(file))
        assertEquals(
            "[x]",
            names(parses(
                "type\nx = 1\nlazy\nimport_ == 1\n",
            )),
        )
    }

    @Test
    fun `assignment targets are declarations`() {
        assertEquals(
            "[a, b, c, d, e]",
            names(parses("a = b = 1\nc, (d, *e) = f\n")),
        )
        assertEquals(
            "[y]",
            names(parses(
                "x.y = 1\nx[0] = 2\nx[0].z = 3\nx += 4\n",
            )),
        )
        assertEquals(
            "[c, d]",
            names(parses(
                "(a or b).c = 1\n[a][0] = 2\n(d) = 3\n",
            )),
        )
        assertEquals(
            "[a, b, c]",
            names(parses(
                "a: int\nb: list[int] = []\nif c := f(): pass\n",
            )),
        )
    }

    @Test
    fun `blocks follow the indentation`() {
        val file = parses(
            "class A:\n    def f(self):\n        if x:\n            pass\n        else: pass\n"
            + "\n# comment\n    def g(self): pass\ndef h(): pass\n",
        )
        val outer = PsiTreeUtil
            .findChildrenOfType(file, PyFunction::class.java)
            .associate { it.name to it.containingClass?.name }
        assertEquals(
            mapOf("f" to "A", "g" to "A", "h" to null),
            outer,
        )
    }

    @Test
    fun `deep nesting is an error, not a stack overflow`() {
        for (open in listOf(
            "(",
            "[",
            "{",
            "-",
            "not ",
            "lambda: ",
            "f(",
            "f[",
            "await ",
            "x if y else ",
            "f'{",
            "a ** ",
        )) {
            val file = broken("x = " + open.repeat(5_000) + "\ndef after(): pass\n")
            assertTrue(
                open,
                "after" in functionsAndClasses(file),
            )
        }
        broken((0 until 500).joinToString("") { " ".repeat(it) + "if x:\n" })
        broken("match x:\n case " + "(".repeat(5_000))
    }

    @Test
    fun `deep nesting that Python accepts`() {
        parses("x = " + "[".repeat(150) + "]".repeat(150) + "\n")
        parses("x = " + "f(".repeat(150) + ")".repeat(150) + "\n")
    }

    @Test
    fun `expressions`() {
        parses(
            """
            a = x if y else z, not a in b, a not in b, a is not b, -a ** -b, a < b <= c != d
            b = [i for i in x if i if not j], {i for i, in x}, {k: v for k, v in x}, (i async for i in x)
            c = {}, {1}, {1, *a}, {1: 2, **a}, (), (1,), [*a, *b], [*a for a in b], {**a for a in b}
            d = x[1], x[1:2], x[::2], x[1:, ...], x[*a], x[a := 1]
            e = f(a, *b, c=1, **d), f(i for i in x), f(a)(b).c[d], f(*a or b, *a if b else c, **d or {})
            g = lambda: 0, lambda a, *b, c=1, **d: (yield), lambda *, a: a, lambda a, /: a
            h = 'a' "b" f'{c!r:>{w}} {x = }' rb'd'
            i = a @ b // c % d << 2 >> 1 & 3 | 4 ^ ~5
        """,
        )
    }

    @Test
    fun `line breaks`() {
        parses("a = (1 +\n  2)\nb = 1 + \\\n  2\nc = f(\n# comment\na,\n)\nd = '''\nx\n'''; e = 1;\nif a: b; c\nd\n")
        parses("a = f'''{\n  b\n}'''\n")
    }

    @Test
    fun `long lines take linear time`() {
        LinearTime(
            20_000,
        ) { "x = " + "a + ".repeat(it) + "\n" }.check { cpuTime { broken(it) } }
        LinearTime(
            20_000,
        ) { "x = [" + "a, ".repeat(it) + "]\n" }.check { cpuTime { parses(it) } }
        LinearTime(1_000) { "a = ".repeat(it) + "1\n" }.check { cpuTime { parses(it) } }
        LinearTime(50_000) { "a;".repeat(it) + "\n" }.check { cpuTime { parses(it) } }
        LinearTime(
            20_000,
        ) { "(".repeat(it) + "\n" + "match ".repeat(it / 4) }.check { cpuTime { broken(it) } }
    }

    @Test
    fun `patterns`() {
        val file = parses(
            """
            match command.split():
                case []: pass
                case [a, *b] | (a, b): pass
                case Point(x=0, y=c) as d if c > 0: pass
                case {"key": e, **f}: pass
                case Color.RED | -1 | 1 + 2j | "s" | None | _: pass
                case g, h: pass
        """,
        )
        assertEquals(
            "[a, b, a, b, c, d, e, f, g, h]",
            names(file),
        )
    }

    @Test
    fun `soft keywords stay names`() {
        parses("match = 1\nmatch(x)\nmatch[x]\ntype = 2\ntype(x)\ncase = lazy = 3\nprint(match, type, case)\nmatch.x\n")
        assertEquals(
            "[A, B, T]",
            names(parses(
                "type A = int\ntype B[T] = list[T]\n",
            )),
        )
        parses("lazy import a\nlazy from b import c\n")
    }

    @Test
    fun `statements`() {
        parses(
            """
            from __future__ import annotations
            from . import a
            from ...b.c import (d as e, f,)
            from g import *
            import h.i as j, k

            @a.b(c)
            @d
            async def f[T: int = str, *Ts, **P](a, /, b: int = 1, *c: *Ts, d, **e) -> list[T]:
                global x, y
                async with a as b, c: pass
                async for i, j in x, y: pass
                else: pass
                with (a as b, c as (d, e),): pass
                with (a or b).c() as d: pass
                with (yield): pass
                try: pass
                except* A as e: pass
                except B, C: pass
                else: pass
                finally: raise A from b
                while x: break
                else: continue
                del a, b[0]
                assert a, b
                x = yield
                y = yield from x
                return *a, b
            class A[T](B, metaclass=C): ...
            class D: x: int; y: str = 1
        """,
        )
    }

    @IgnorableReturnValue
    private fun broken(code: String): PsiFile {
        val file = myFixture.configureByText("a.py", code)
        assertNotNull(PsiTreeUtil.findChildOfType(
            file,
            PsiErrorElement::class.java,
        ))
        return file
    }

    private fun functionsAndClasses(file: PsiFile): String {
        return PsiTreeUtil
            .findChildrenOfAnyType(
                file,
                PyFunction::class.java,
                PyClass::class.java,
            )
            .map { (it as PsiNamedElement).name }
            .toString()
    }

    private fun names(file: PsiFile): String {
        return PsiTreeUtil
            .findChildrenOfType(file, PyNamedDecl::class.java)
            .map { it.name }
            .toString()
    }

    @IgnorableReturnValue
    private fun parses(code: String): PsiFile {
        return myFixture.parses("a.py", code.trimIndent())
    }
}
