package me.kevinlot.lite.dart

import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.cpuTime
import me.kevinlot.lite.core.parseTime
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile file must not freeze the IDE or overflow the stack. */
@RunWith(JUnit4::class)
class DartSecurityTest : DartTestCase() {
    private companion object {
        val OPENINGS = listOf(
            "!",
            "\"\${",
            "(",
            "() => ",
            "({",
            "(a, ",
            "<",
            "@A(",
            "@A<",
            "A Function(",
            "A<",
            "A<(",
            "[",
            "a ? ",
            "a ?? ",
            "a(",
            "a + ",
            "a < ",
            "a = ",
            "a..b(",
            "a: ",
            "await ",
            "case (",
            "class A { ",
            "const [",
            "do ",
            "final (",
            "for (a in ",
            "for (var a in ",
            "if (a case ",
            "if (a) ",
            "if (a) b; else ",
            "switch (a) { ",
            "switch (a) { case ",
            "try { ",
            "void a() { ",
            "void a({A b = ",
            "{ ",
            "{a: ",
        )
    }

    @Test
    fun `a long chain of aliases does not overflow the stack`() {
        val aliases = (0..<3_000).joinToString(" ") { "typedef A$it = A${it + 1};" }
        val file = myFixture.configureByText(
            "a.dart",
            "$aliases void f(A0 a) { a.b(); A0 g = (x) => x.c(); }",
        )
        assertNotEmpty(LiteCorpus.targets("a.dart", file))
    }

    /** A long message must not overflow the stack of the `.arb` token regex. */
    @Test
    fun `a long message does not overflow the stack`() {
        val found = targets(
            TestFile(
                "lib/main.dart",
                "void f(dynamic context) { context.l10n.<ref>hello; }",
            ),
            TestFile(
                "lib/l10n/app_en.arb",
                "{ \"hello\": \"" + "x".repeat(40_000) + "\" }",
            ),
        )
        assertEquals(1, found.size)
    }

    /** A type that names itself: the editor meets it while the user types. */
    @Test
    fun `a type that names itself does not overflow the stack`() {
        val codes = listOf(
            "class A extends A { void f() { b(); } }",
            "class A extends B {} class B extends A {} void f(A a) { a.b(); }",
            "class A<T extends A<T>> { T t; void f(A<A> a) { a.t.t.b(); t.b(); } }",
            "class A<T> extends A<A<T>> { T t; } void f(A<int> a) { a.t.b(); for (final x in a) { x.b(); } }",
            "extension X<T extends T> on T { void g() {} } class A {} void f(A a) { a.g(); a.h(); }",
            "typedef F = F; void f(F a) { a.b(); a(1).c(); F g = (x) => x.c(); }",
            "typedef F = G; typedef G = F; void f(F a) { a.b(); a(1).c(); F g = (x) => x.c(); }",
            "typedef F<T> = F<F<T>>; void f(F<int> a) { a.b(); a(1).c(); }",
            "typedef F<T> = F<T> Function(F<T>); void f(F<int> a) { a.b(); a(a).c(); F<int> g = (x) => x.c(); }",
            "typedef R = (R, R); void g<T>(R a, T t) {} void f(R r) { g(r, 1).b(); }",
            "typedef R = (R, R); void f(R r) { r.\$1.\$1.b(); final (a, b) = r; a.c(); }",
            "void f<T extends T>(T a) { a.b(); }",
            "void f<T extends U, U extends T>(T a) { a.b(); }",
        )
        codes.forEach { code ->
            val file = myFixture.configureByText("a.dart", code)
            assertNotEmpty(LiteCorpus.targets("a.dart", file))
        }
    }

    /** The argument of each alias has two times the one before: 2^40 types at the end. */
    @Test
    fun `aliases that double their argument give no type`() {
        val aliases = (0..<40).joinToString(
            " ",
        ) { "typedef A$it<T> = A${it + 1}<Map<T, T>>;" }
        val file = myFixture.configureByText(
            "a.dart",
            "$aliases typedef A40<T> = List<T>; class Map<K, V> {} class List<E> { E e; } void f(A0<int> a) { "
            + "a.e.b(); }",
        )
        assertNotEmpty(LiteCorpus.targets("a.dart", file))
    }

    @Test
    fun `aliases that name the next one two times do not double the work`() {
        val aliases = (0..<40).joinToString(
            " ",
        ) { "typedef A$it = Map<A${it + 1}, A${it + 1}>;" }
        val file = myFixture.configureByText(
            "a.dart",
            "$aliases class Map<K, V> {} void f(A0 a) { a.b(); }",
        )
        assertNotEmpty(LiteCorpus.targets("a.dart", file))
    }

    @Test
    fun `brackets that are not closed parse in linear time`() {
        OPENINGS.forEach { open ->
            LinearTime(8_000, from = 2_000) { open.repeat(it) }.check(::parseTime)
            LinearTime(
                8_000,
                from = 2_000,
            ) { "void f() { " + open.repeat(it) }.check(::parseTime)
        }
    }

    /** The type of `x` needs the type of the call, and the closure uses `x` more than one time. */
    @Test
    fun `closures in parentheses resolve in linear time`() {
        LinearTime(
            12,
            from = 3,
        ) {
            "class A { A b(Object x, Object y) => this; } T run<T>(T Function(A) f) => throw 0; void f(bool c) { "
                .plus("run(c ? (x) => x${".b(x, x)".repeat(it)} : null).b(1, 2); }")
        }.check(::resolveTime)
    }

    @Test
    fun `deep code does not overflow the stack`() {
        OPENINGS.forEach { open ->
            val code = "void f() { " + open.repeat(5_000)
            assertEquals(
                open,
                code.length,
                myFixture.configureByText("a.dart", code).textLength,
            )
        }
    }

    @Test
    fun `long chains of calls resolve in linear time`() {
        LinearTime(
            4_000,
            from = 1_000,
        ) { "class A { A b() => this; } void f(A a) { a${".b()".repeat(it)}; }" }.check(::resolveTime)
        LinearTime(
            20,
            from = 5,
        ) {
            "class A { T b<T>(T Function(A) f) => throw 0; } void f(A a) { a${".b((x) => x)".repeat(it)}; }"
        }.check(::resolveTime)
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", ".a", "(b)", "[c]").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "void f() { a" + link.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `long lists parse in linear time`() {
        listOf(
            "a, ",
            "a ",
            "a\n",
            "@A ",
            "$",
            "\"$",
            "/*",
            "late ",
            "> ",
            "int a = 1;\n",
            "\n",
            "get ",
            "a: ",
        ).forEach { item ->
            LinearTime(
                8_000,
                from = 2_000,
            ) { "void f() { g(" + item.repeat(it) }.check(::parseTime)
            LinearTime(
                8_000,
                from = 2_000,
            ) { "void f() { " + item.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { item.repeat(it) }.check(::parseTime)
        }
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, DartLanguage, "a.dart", code)
    }

    private fun resolveTime(code: String): Long {
        val file = myFixture.configureByText("a.dart", code)
        return cpuTime { assertNotEmpty(LiteCorpus.targets("a.dart", file)) }
    }
}
