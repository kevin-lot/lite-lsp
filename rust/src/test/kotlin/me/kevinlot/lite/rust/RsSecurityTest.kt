package me.kevinlot.lite.rust

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.util.Collections
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.io.path.createTempDirectory
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.loadNow
import me.kevinlot.lite.core.methodOf
import me.kevinlot.lite.core.parseTime
import me.kevinlot.lite.rust.cargo.CargoProjects
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Code of an opened project must not run, and a hostile file must not freeze the IDE or overflow the stack. */
@RunWith(JUnit4::class)
class RsSecurityTest : BasePlatformTestCase() {
    private companion object {
        const val FAKE_TOKEN = "FAKE-TOKEN-1234"
        const val ITERATOR = (
            "trait Iterator { type Item; fn map<B, F: FnMut(Self::Item) -> B>(self, f: F) -> Map<Self, F>; } "
            + "struct S; impl Iterator for S { type Item = u8; } struct Map<I, F>(I, F); "
            + "impl<B, I: Iterator, F: FnMut(I::Item) -> B> Iterator for Map<I, F> { type Item = B; }"
        )
        const val TRUST_HEADLESS_DISABLED = "idea.trust.headless.disabled"

        val LISTS = listOf(
            "#",
            "#![a]",
            "#[a] ",
            "'a ",
            "/*",
            ";",
            "> ",
            "A::<B>; ",
            "a ",
            "a!() ",
            "a!{} ",
            "a, ",
            "a: ",
            "async ",
            "const ",
            "let a = 1;\n",
            "pub ",
            "r#",
            "unsafe ",
            "| ",
        )

        val OPENINGS = listOf(
            "!",
            "#[a(",
            "#[a] ",
            "&",
            "&&",
            "(",
            "(a, ",
            "*",
            "-",
            "<",
            "<A as ",
            "A { a: ",
            "A::<",
            "Box<dyn ",
            "[",
            "a && ",
            "a + ",
            "a = ",
            "a!(",
            "a![",
            "a(",
            "async move ",
            "const A: ",
            "const { ",
            "dyn for<'a> ",
            "fn a() { ",
            "fn a(b: ",
            "for a in ",
            "for<'a: ",
            "for<'a> ",
            "for<T: ",
            "if a { } else ",
            "if let ",
            "impl A { ",
            "let ",
            "let (",
            "let A { a: ",
            "loop { ",
            "match a { ",
            "match a { b => ",
            "mod a { ",
            "return ",
            "type A = ",
            "unsafe { ",
            "use a::{",
            "vec![",
            "while ",
            "{ ",
            "|a| ",
            "|| ",
        )
    }

    @Test
    fun `a long chain of aliases does not overflow the stack`() {
        val aliases = (0..<3_000).joinToString(" ") { "type A$it = A${it + 1};" }
        val file = myFixture.configureByText(
            "a.rs",
            "$aliases fn f(a: A0) { a.b(); }",
        )
        assertNotEmpty(LiteCorpus.targets("a.rs", file))
    }

    /** An error of `cargo metadata` quotes the address of a git dependency: its token must not reach `idea.log`. */
    @Test
    fun `a token in a dependency address does not reach the log`() {
        if (CargoProjects.findTool("cargo") == null) return
        val root = createTempDirectory("lite").toFile()
        val logged = Collections.synchronizedList(mutableListOf<String>())
        val handler = object : Handler() {
            override fun close() {}

            override fun flush() {}

            override fun publish(record: LogRecord) {
                logged.add(record.message)
            }
        }
        val log = Logger.getLogger("")
        log.addHandler(handler)
        try {
            File(root, "Cargo.toml")
                .writeText(
                    "[package]\nname = \"p\"\nversion = \"0.1.0\"\nedition = \"2021\"\n\n"
                    + "[dependencies]\nx = { git = \"https://lite:$FAKE_TOKEN@127.0.0.1:9/x.git\" }\n",
                )
            File(root, "src/lib.rs")
                .apply { parentFile.mkdirs() }
                .writeText("")
            val run = methodOf(
                CargoProjects::class.java,
                "runCargoMetadata",
            )
            run.invoke(
                CargoProjects.getInstance(project),
                root.path,
            )
            assertTrue(
                "cargo failed without a log line",
                logged.any { "cargo metadata" in it },
            )
            assertEmpty(logged.filter { FAKE_TOKEN in it })
            assertTrue(
                "the address is not kept",
                logged.any { "https://***@127.0.0.1:9/x.git" in it },
            )
        } finally {
            log.removeHandler(handler)
            root.deleteRecursively()
        }
    }

    /** A type that names itself: the editor meets it while the user types. */
    @Test
    fun `a type that names itself does not overflow the stack`() {
        val codes = listOf(
            "fn f<T: T>(a: T) { a.b(); }",
            "struct S; impl Deref for S { type Target = S; } fn f(a: S) { a.b(); }",
            "struct S; impl Iterator for S { type Item = Self::Item; } fn f(a: S) { for b in a { b.c(); } }",
            "struct S; impl T for S { type A = Self::B; type B = Self::A; fn f(a: Self::A) { a.b(); } }",
            "struct S<A, B = S<A>, C = S<A>>(A); fn f(a: S<u8>) { a.b(); }",
            "struct S<T>(T); impl<T> Deref for S<T> { type Target = S<S<T>>; } fn f(a: S<u8>) { a.b(); }",
            "struct S; trait T { type Item; } impl T for S { type Item = Self::Item; fn f(a: Self::Item) { a.b(); } "
            + "}",
            "trait A: B {} trait B: A {} fn f<T: A>(a: T) { a.b(); }",
            "trait A { fn b(&self); } trait B {} impl<T: B> A for T {} impl<T: A> B for T {} fn f(a: u8) { a.b(); }",
            "trait A<B, C = Box<dyn A<B>>> { fn b(&self); } fn f(a: &dyn A<u8>) { a.b(); }",
            "type A = A; fn f(a: A) { a.b(); }",
            "type A<T> = A<A<T>>; fn f(a: A<u8>) { a.b(); }",
        )
        codes.forEach { code ->
            val file = myFixture.configureByText("a.rs", code)
            assertNotEmpty(LiteCorpus.targets("a.rs", file))
        }
    }

    @Test
    fun `a type through many calls, operators or variables does not overflow the stack`() {
        val codes = listOf(
            "a" + ".map(|b| b)".repeat(2_000),
            "a" + " + a".repeat(2_000),
            "a" + " as u8".repeat(2_000),
            (1..2_000).joinToString(" ") { "let a = a.map(|b| b);" } + " a",
        )
        codes.forEach { code ->
            val file = myFixture.configureByText(
                "a.rs",
                "$ITERATOR fn f(a: S) { let c = { $code }; c.d(); }",
            )
            assertNotEmpty(LiteCorpus.targets("a.rs", file))
        }
    }

    @Test
    fun `aliases that name the next one two times do not double the work`() {
        val aliases = (0..<40).joinToString(
            " ",
        ) { "type A$it = (A${it + 1}, A${it + 1});" }
        val file = myFixture.configureByText(
            "a.rs",
            "$aliases fn f(a: A0) { a.b(); }",
        )
        assertNotEmpty(LiteCorpus.targets("a.rs", file))
    }

    @Test
    fun `aliases that use their parameter two times do not double the type`() {
        for (argument in listOf("P<T, T>", "(T, T)", "&(T, [T; 1])")) {
            val aliases = (0..<60).joinToString(
                " ",
            ) { "type A$it<T> = A${it + 1}<$argument>;" }
            val types = "struct P<A, B>(A, B); struct S<T>(T); $aliases type A60<T> = T;"
            val file = myFixture.configureByText(
                "a.rs",
                "$types impl S<A0<u8>> { fn b(&self) {} } fn f(a: S<A0<u8>>) { a.b(); }",
            )
            assertNotEmpty(LiteCorpus.targets("a.rs", file))
        }
    }

    @Test
    fun `brackets that are not closed parse in linear time`() {
        OPENINGS.forEach { open ->
            LinearTime(8_000, from = 2_000) { open.repeat(it) }.check(::parseTime)
            LinearTime(
                8_000,
                from = 2_000,
            ) { "fn f() { " + open.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `deep code does not overflow the stack`() {
        OPENINGS.forEach { open ->
            val code = "fn f() { " + open.repeat(5_000)
            assertEquals(
                open,
                code.length,
                myFixture.configureByText("a.rs", code).textLength,
            )
        }
    }

    @Test
    fun `deep names of assembly arguments do not overflow the stack`() {
        val code = "fn f() { asm!(" + "a = ".repeat(50_000) + "1) }"
        assertEquals(
            code.length,
            myFixture.configureByText("a.rs", code).textLength,
        )
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", ".a", "(b)", "[c]", "?").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "fn f() { a" + link.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `long lists parse in linear time`() {
        LISTS.forEach { item ->
            LinearTime(
                8_000,
                from = 2_000,
            ) { "fn f() { g(" + item.repeat(it) }.check(::parseTime)
            LinearTime(
                8_000,
                from = 2_000,
            ) { "fn f() { " + item.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { item.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `nested macros and brackets that are closed parse in linear time`() {
        listOf(
            "(" to ")",
            "[" to "]",
            "{ " to " }",
            "vec![" to "]",
            "a!(" to ")",
            "#[a(" to ")] b",
        ).forEach { (open, close) ->
            LinearTime(
                8_000,
                from = 2_000,
            ) { "fn f() { " + open.repeat(it) + close.repeat(it) + " }" }
                .check(::parseTime)
        }
    }

    /** Each macro is read as expressions, then again as tokens. */
    @Test
    fun `nested macros with a syntax of their own parse in linear time`() {
        LinearTime(
            8_000,
            from = 2_000,
        ) { "fn f() { " + "a!(".repeat(it) + " => )".repeat(it) + " }" }
            .check(::parseTime)
        LinearTime(
            8_000,
            from = 2_000,
        ) { "fn f() { " + "a!(b, => c); ".repeat(it) + " }" }.check(::parseTime)
    }

    /** In an untrusted project, the `rustc` that `.cargo/config.toml` names must not run. */
    @Test
    fun `the rustc of the project's cargo config does not run`() {
        checkConfigDoesNotRun("rustc")
    }

    /** The same for `rustc-wrapper`. */
    @Test
    fun `the rustc wrapper of the project's cargo config does not run`() {
        checkConfigDoesNotRun("rustc-wrapper")
    }

    /** Loads the crate of a project that the user did not trust, with [key] of its cargo config set to a script. */
    private fun checkConfigDoesNotRun(key: String) {
        if (CargoProjects.findTool("cargo") == null) return
        val root = createTempDirectory("lite").toFile()
        // In tests the platform trusts every project, unless this property says otherwise.
        val headless = System.setProperty(TRUST_HEADLESS_DISABLED, "false")
        try {
            TrustedProjects.setProjectTrusted(project, false)
            val marker = File(root, "marker")
            val tool = File(root, "tool").apply {
                writeText("#!/bin/sh\necho ran > '${marker.path}'\nexit 1\n")
                setExecutable(true)
            }
            File(root, "Cargo.toml").writeText("[package]\nname = \"p\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            File(root, "src/main.rs")
                .apply { parentFile.mkdirs() }
                .writeText("fn main() {}\n")
            File(root, ".cargo/config.toml")
                .apply { parentFile.mkdirs() }
                .writeText("[build]\n$key = \"${tool.path}\"\n")
            val cargo = CargoProjects.getInstance(project)
            loadNow(
                cargo,
                EnvironmentKey(File(root, "Cargo.toml").path),
            )
            assertFalse("the project's $key ran", marker.isFile)
        } finally {
            TrustedProjects.setProjectTrusted(project, true)
            restore(TRUST_HEADLESS_DISABLED, headless)
            root.deleteRecursively()
        }
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, RsLanguage, "a.rs", code)
    }

    /** Gives back the [value] that the system property [key] had before the test (null: none). */
    private fun restore(
        key: String,
        value: String?,
    ) {
        if (value == null) {
            System.clearProperty(key)
            return
        }
        System.setProperty(key, value)
    }
}
