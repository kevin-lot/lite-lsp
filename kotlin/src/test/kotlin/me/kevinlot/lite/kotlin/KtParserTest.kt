package me.kevinlot.lite.kotlin

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.parses
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtEnumEntry
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtImportDirective
import me.kevinlot.lite.kotlin.psi.KtNamedDeclaration
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The parser: the tree of valid and broken code. */
@RunWith(JUnit4::class)
class KtParserTest : BasePlatformTestCase() {
    /** The next line has a declaration, but `context(a)` has no type: it is a call. */
    @Test
    fun `a call of context is not a list of parameters`() {
        assertEquals(
            listOf("context(a)", "context(1)"),
            texts(
                "a.kt",
                "fun f() { context(a)\n val b = 1\n context(1)\n fun c() {} }",
                E.CALL_EXPRESSION,
            ),
        )
        assertEquals(
            listOf("context(a: A) fun b() {}"),
            texts(
                "a.kts",
                "context(a: A) fun b() {}",
                E.FUN,
            ),
        )
    }

    @Test
    fun `a function after a class without a body is not in the class`() {
        val names = find<KtNamedDeclaration>(
            "a.kt",
            "class A\n@B private fun c() {}\nclass D private constructor(val e: Int)",
        )
            .map { it.name }
        assertEquals(listOf("A", "c", "D", "e"), names)
    }

    @Test
    fun `accessors`() {
        val code = (
            "class A {\n var a: Int = 1\n  private set\n val b get() = 1\n var c: Int; get() = 1; set(value) {}\n "
            + "val get = 1 }"
        )
        assertEquals(
            listOf(
                "private set",
                "get() = 1",
                "get() = 1",
                "set(value) {}",
            ),
            texts("a.kt", code, E.PROPERTY_ACCESSOR),
        )
        assertEquals(
            listOf("a", "b", "c", "get"),
            find<KtProperty>("a.kt", code).map { it.name },
        )
    }

    /** `get("/")` after a property of a script is a call, not an accessor. */
    @Test
    fun `accessors of a script`() {
        val code = "val a = 1\nget(\"/\") { }\nval b\n  get() = 1\n"
        assertEquals(
            listOf("get() = 1"),
            texts("a.kts", code, E.PROPERTY_ACCESSOR),
        )
        assertEquals(
            listOf("get(\"/\") { }"),
            texts("a.kts", code, E.CALL_EXPRESSION),
        )
    }

    @Test
    fun `an annotation before a type in parentheses has no arguments`() {
        assertEquals(
            listOf("(Int) -> Unit"),
            texts(
                "a.kt",
                "val a: @Composable (Int) -> Unit = b",
                E.FUNCTION_TYPE,
            ),
        )
        assertEquals(
            listOf("(1)"),
            texts(
                "a.kt",
                "fun a(@B(1) c: Int) {}",
                E.VALUE_ARGUMENT_LIST,
            ),
        )
    }

    @Test
    fun `an argument of an annotation is no modifier`() {
        assertEmpty(find<KtEnumEntry>(
            "a.kt",
            "@A(enum = B::class) class C { val d = 1 }",
        ))
        assertEquals(
            1,
            find<KtEnumEntry>("a.kt", "@A(b) enum class C { D }").size,
        )
    }

    @Test
    fun `an empty file parses`() {
        myFixture.parses("Empty.kt", "")
        myFixture.parses("empty.gradle.kts", "")
    }

    @Test
    fun `an import that is not complete does not take the next one`() {
        val file = myFixture.configureByText(
            "a.kt",
            "import\nimport a.\nimport b.C\n",
        )
        assertEquals(
            listOf("import", "import a.", "import b.C"),
            PsiTreeUtil.findChildrenOfType(file, KtImportDirective::class.java).map { it.text },
        )
    }

    @Test
    fun `broken code does not stop the parser`() {
        val file = myFixture.configureByText(
            "a.kt",
            "fun a( {\nval = (1 +\n}\n) ] class B { fun c( }\n\"d \${e\nclass F",
        )
        assertNotNull(PsiTreeUtil.findChildOfType(
            file,
            PsiErrorElement::class.java,
        ))
        assertEquals(file.text.length, file.node.textLength)
        assertTrue(PsiTreeUtil.findChildrenOfType(file, KtClass::class.java).any { it.name == "F" })
    }

    @Test
    fun `comparisons are not type arguments`() {
        assertEmpty(texts(
            "a.kt",
            "val a = when { b < c -> d\n e > f -> g }\nval h = i < j",
            E.TYPE_ARGUMENT_LIST,
        ))
        assertEmpty(texts(
            "a.kt",
            "val a = f(b < c, d > 1, e < g, h > -i, j < k, l > \"\")",
            E.TYPE_ARGUMENT_LIST,
        ))
        assertEquals(
            listOf("<B, (C) -> D>"),
            texts(
                "a.kt",
                "val a = b<B, (C) -> D>(c)",
                E.TYPE_ARGUMENT_LIST,
            ),
        )
        assertEquals(
            listOf("<B>", "<C>"),
            texts(
                "a.kt",
                "val a = b<B> { }\nval c = A<C>::class",
                E.TYPE_ARGUMENT_LIST,
            ),
        )
    }

    @Test
    fun `context parameters of a function without a name`() {
        assertEquals(
            listOf("context(a: A) fun() {}"),
            texts(
                "a.kt",
                "val b = context(a: A) fun() {}",
                E.FUN,
            ),
        )
        assertEquals(
            listOf("context(b)"),
            texts(
                "a.kts",
                "val a = context(b)\nfun c() {}",
                E.CALL_EXPRESSION,
            ),
        )
    }

    @Test
    fun `enum entries and members`() {
        val code = "enum class A(val a: Int) { @X B(1), C(2) { override fun d() {} }, open; fun d() {} }"
        assertEquals(
            listOf("B", "C", "open"),
            find<KtEnumEntry>("a.kt", code).map { it.name },
        )
        assertEquals(2, find<KtFunction>("a.kt", code).size)
    }

    @Test
    fun `labels and jumps`() {
        assertEquals(
            listOf("a@", "@a", "@B"),
            texts(
                "a.kt",
                "fun f() { a@ for (i in j) { break@a }\n this@B.c() }",
                E.LABEL,
            ),
        )
    }

    @Test
    fun `lambdas and their parameters`() {
        val code = "fun f() { a { b, (c, d), e: (Int) -> Unit -> b }\n g { h(i) }\n if (j) { k } }"
        assertEquals(
            listOf(
                "{ b, (c, d), e: (Int) -> Unit -> b }",
                "{ h(i) }",
            ),
            texts("a.kt", code, E.FUNCTION_LITERAL),
        )
        val parameters = find<KtParameter>("a.kt", code)
            .filter { it.parent.parent.node.elementType == E.FUNCTION_LITERAL }
        assertEquals(
            listOf("b", null, "e"),
            parameters.map { it.name },
        )
    }

    /** `by a { … }`: the braces are the body of the class. */
    @Test
    fun `no lambda after the delegate of a class`() {
        assertEquals(
            listOf("{ fun d() {} }"),
            texts(
                "a.kt",
                "class A : B by c { fun d() {} }",
                E.CLASS_BODY,
            ),
        )
        assertEquals(
            listOf("{ d }"),
            texts(
                "a.kt",
                "class A : B by (c { d })",
                E.FUNCTION_LITERAL,
            ),
        )
    }

    @Test
    fun `precedence of the operators`() {
        assertEquals(
            listOf(
                "a || b && c == d + e * f",
                "b && c == d + e * f",
                "c == d + e * f",
                "d + e * f",
                "e * f",
            ),
            texts(
                "a.kt",
                "val x = a || b && c == d + e * f",
                E.BINARY_EXPRESSION,
            ),
        )
        assertEquals(
            listOf("a - b - c", "a - b"),
            texts(
                "a.kt",
                "val x = a - b - c",
                E.BINARY_EXPRESSION,
            ),
        )
        assertEquals(
            listOf("a is B && c", "a ?: b shl 2"),
            texts(
                "a.kt",
                "val x = a is B && c\nval y = a ?: b shl 2",
                E.BINARY_EXPRESSION,
            ).take(2),
        )
        assertEquals(
            listOf("-a as B"),
            texts(
                "a.kt",
                "val x = -a as B",
                E.BINARY_WITH_TYPE,
            ),
        )
    }

    @Test
    fun `receivers`() {
        fun receiver(code: String): String? {
            return find<KtFunction>("a.kt", code)
                .single()
                .receiverTypeReference
                ?.text
        }
        assertEquals(
            "A.B<C>?",
            receiver("fun A.B<C>?.d() {}"),
        )
        assertEquals(
            "(A) -> B",
            receiver("fun ((A) -> B).d() {}").orEmpty().removeSurrounding("(", ")"),
        )
        assertEquals("@X A", receiver("fun <T> @X A.d() {}"))
        assertNull(receiver("fun d(a: A.B) {}"))
    }

    @Test
    fun `sample parses without errors`() {
        val file = myFixture.parses(
            "sample.kt",
            File("src/test/testData/parser/sample.kt").readText(),
        )
        assertEquals(KtFile::class.java, file.javaClass)
    }

    @Test
    fun `script parses top level statements`() {
        myFixture.parses(
            "build.gradle.kts",
            "@file:Suppress(\"a\")\nimport a.b\nplugins { kotlin(\"jvm\") }\nval x = 1\nprintln(x)\n",
        )
    }

    @Test
    fun `statements end with their line`() {
        val code = "fun f() {\n a\n -b\n c\n  .d()\n  ?.e()\n  ?: g\n h\n (i)\n}"
        assertEquals(
            listOf("-b"),
            texts("a.kt", code, E.PREFIX_EXPRESSION),
        )
        assertEquals(
            listOf("c\n  .d()\n  ?.e()\n  ?: g"),
            texts("a.kt", code, E.BINARY_EXPRESSION),
        )
        assertEquals(
            listOf("(i)"),
            texts("a.kt", code, E.PARENTHESIZED),
        )
    }

    @Test
    fun `types`() {
        myFixture.parses(
            "a.kt",
            """
            typealias A<T> = (T & Any)?
            val a: suspend B.(c: Int, @X D?) -> Map<in E, *>? = b
            val c: context(D) () -> dynamic = e
            context(f: F, G) fun <reified T : H> g(vararg h: T): I where T : J, T : K = l
            """,
        )
    }

    /** `data`, `value`, `open`… are names when no declaration follows. */
    @Test
    fun `words of modifiers as names`() {
        val file = myFixture.parses(
            "a.kt",
            "fun f(data: Int) {\n data = 1\n value.open()\n inner(context(a)) { }\n data class A\n}",
        )
        assertEquals(
            listOf("A"),
            PsiTreeUtil.findChildrenOfType(file, KtClass::class.java).map { it.name },
        )
    }

    private inline fun <reified T : PsiElement> find(
        name: String,
        code: String,
    ): List<T> {
        return PsiTreeUtil
            .findChildrenOfType(
                myFixture.parses(name, code),
                T::class.java,
            )
            .toList()
    }

    /** The text of the nodes of [type]. [code] has no syntax error. */
    private fun texts(
        name: String,
        code: String,
        type: IElementType,
    ): List<String> {
        return find<PsiElement>(name, code)
            .filter { it.node.elementType == type }
            .map { it.text }
    }
}
