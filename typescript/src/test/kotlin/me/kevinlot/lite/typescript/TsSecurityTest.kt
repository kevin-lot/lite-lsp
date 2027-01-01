package me.kevinlot.lite.typescript

import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.EnvironmentKey
import me.kevinlot.lite.core.FilePath
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.LiteEnvironments
import me.kevinlot.lite.core.LiteLoads
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.cpuTime
import me.kevinlot.lite.core.parseTime
import me.kevinlot.lite.core.runningLoad
import me.kevinlot.lite.typescript.psi.ModuleSpecifier
import me.kevinlot.lite.typescript.resolve.TsEnvironments
import me.kevinlot.lite.typescript.resolve.TsModules
import me.kevinlot.lite.typescript.resolve.TsProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * A hostile project must not make a folder out of the project a library root, and a hostile file must not freeze the
 * IDE.
 */
@RunWith(JUnit4::class)
class TsSecurityTest : BasePlatformTestCase() {
    /**
     * A manifest that changes while its project loads is read again. The load may have read the files before the change
     * (`npm install` writes for seconds): else its project keeps the old packages until the next change.
     */
    @Test
    fun `a change during a load is read after it`() {
        val root = FileUtil.createTempDirectory("lite", null)
        File(root, "package.json").writeText("{ \"dependencies\": { \"lib\": \"1\" } }")
        File(root, "node_modules/lib").mkdirs()
        val envs = TsEnvironments.getInstance(project)
        // the state of a load that read the project before `npm install` and is still running
        envs.setForTests(TsProjectEnv(
            ProjectRoot(root.path),
            emptyList(),
            null,
        ))
        val loads = LiteEnvironments::class.java
            .getDeclaredField("loads")
            .apply { isAccessible = true }
            .get(envs) as LiteLoads
        val running = runningLoad(loads, EnvironmentKey(root.path))
        envs.reload(listOf(
            FilePath("${root.path}/package.json"),
        ))
        running()
        val deadline = System.currentTimeMillis() + 5_000
        while (envs.all().none { it.packages.isNotEmpty() } && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals(
            listOf(LibraryRoot(
                File(root, "node_modules/lib").canonicalPath,
            )),
            envs.all().single { it.root == ProjectRoot(root.path) }.packages,
        )
    }

    @Test
    fun `a dependency name never leaves node_modules`() {
        val base = FileUtil.createTempDirectory("lite", null)
        File(base, "outside").mkdirs()
        val project = File(base, "project/app")
        File(project, "node_modules/lib").mkdirs()
        val names = listOf(
            "..",
            "../..",
            "../../../outside",
            "@scope/../../..",
            "lib/../..",
            "lib",
        )
        File(project, "package.json")
            .writeText(names.joinToString(
                ", ",
                "{ \"dependencies\": { ",
                " } }",
            ) { "\"$it\": \"1\"" })
        assertEquals(
            listOf(LibraryRoot(
                File(project, "node_modules/lib").canonicalPath,
            )),
            TsEnvironments.packagesOf(project),
        )
    }

    @Test
    fun `a hierarchy with shared parents is visited once`() {
        val types = (0..<40).joinToString(
            "\n",
        ) { i -> listOf("A", "B").joinToString(
            "\n",
        ) { "interface $it$i extends A${i + 1}, B${i + 1} {}" } }
        val file = myFixture.configureByText("a.ts", "$types\nlet a: A0; a.missing;")
        assertNotEmpty(LiteCorpus.targets("a.ts", file))
    }

    /** A link in `node_modules` must not make a folder outside the project a library root, which the IDE indexes. */
    @Test
    fun `a link in node_modules leads only to a package of that name`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val home = File(base, "home").apply { mkdirs() }
        File(home, "secret.txt").writeText("fake secret for a test\n")
        val linked = File(base, "linked").apply { mkdirs() }
        File(linked, "package.json").writeText("{ \"name\": \"linked\" }")
        val project = File(base, "project")
        File(project, "node_modules").mkdirs()
        File(project, "package.json").writeText("{ \"dependencies\": { \"home\": \"1\", \"linked\": \"1\" } }")
        java.nio.file.Files.createSymbolicLink(
            File(project, "node_modules/home").toPath(),
            home.toPath(),
        )
        java.nio.file.Files.createSymbolicLink(
            File(project, "node_modules/linked").toPath(),
            linked.toPath(),
        )
        assertEquals(
            listOf(LibraryRoot(linked.canonicalPath)),
            TsEnvironments.packagesOf(project),
        )
    }

    /** A `workspaces` pattern must not make the packages of another project library roots. */
    @Test
    fun `a type that contains itself ends`() {
        listOf(
            "interface Promise<T> {} interface P extends Promise<P> {} let p: P; async function f() { (await p).b; }",
            "type F<T> = () => F<T>; declare function f<T>(x: F<T>): T; let g: F<number>; f(g).b;",
            "type F<T> = (x: F<T>) => void; declare function f<T>(x: F<T>): T; let g: F<number>; f(g).b;",
            "interface F<T> { (): F<T>; a: F<T> } declare function f<T>(x: F<T>): T; let g: { (): typeof g }; "
            + "f(g).b;",
        ).forEach { code ->
            val file = myFixture.configureByText("a.ts", code)
            assertNotEmpty(LiteCorpus.targets("a.ts", file))
        }
    }

    @Test
    fun `a workspace never leaves the project`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val other = File(base, "other/app")
        File(other, "node_modules/lib").mkdirs()
        File(other, "node_modules/lib/package.json").writeText("{ \"name\": \"lib\" }")
        File(other, "package.json").writeText("{ \"dependencies\": { \"lib\": \"1\" } }")
        val project = File(base, "project").apply { mkdirs() }
        File(project, "package.json").writeText("{ \"workspaces\": [\"../other/*\", \"../other/app\"] }")
        assertEquals(
            emptyList<LibraryRoot>(),
            TsEnvironments.packagesOf(project),
        )
    }

    @Test
    fun `aliases that name the next one three times do not multiply the work`() {
        val aliases = (0..<40).joinToString(
            " ",
        ) { "type A$it = A${it + 1} | A${it + 1} | A${it + 1};" }
        val file = myFixture.configureByText("a.ts", "$aliases let a: A0; a.b;")
        assertNotEmpty(LiteCorpus.targets("a.ts", file))
    }

    @Test
    fun `aliases that use their parameter two times do not double the type`() {
        for (argument in listOf(
            "P<T, T>",
            "{ x: T; y: T }",
            "(x: T) => T",
        )) {
            val aliases = (0..<36).joinToString(
                " ",
            ) { "type A$it<T> = A${it + 1}<$argument>;" }
            val code = "interface P<A, B> {} $aliases type A36<T> = T | string; let a: A0<number>; a.b;"
            val file = myFixture.configureByText("a.ts", code)
            assertNotEmpty(LiteCorpus.targets("a.ts", file))
        }
    }

    /** No package has these names: the import stays unresolved, without an exception. */
    @Test
    fun `an import that is not a package name resolves to nothing`() {
        val file = myFixture.addFileToProject("app/main.ts", "export {}")
        for (written in listOf("@", "@.", "@..", "@@", "@/", "node:@@")) {
            assertEmpty(
                written,
                TsModules.resolve(file, ModuleSpecifier(written)),
            )
        }
    }

    @Test
    fun `deep code does not fill the stack`() {
        listOf(
            "id(" to ")",
            "[" to "]",
            "{ a: " to " }",
            "x => " to "",
            "id(x => " to ")",
        ).forEach { (open, close) ->
            val file = myFixture.configureByText(
                "a.ts",
                "declare function id<T>(x: T): T;\nlet a: any = ${open.repeat(3_000)}x => x.b${close.repeat(3_000)};",
            )
            assertNotEmpty(LiteCorpus.targets("a.ts", file))
        }
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", " as a", "!", ".a", "(a)", "[a]").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "a" + link.repeat(it) }.check(::parseTime)
        }
        LinearTime(
            32_000,
            from = 2_000,
        ) { "<a" + ".a".repeat(it) }
            .check { parseTime(project, TsLanguage, "a.tsx", it) }
        LinearTime(
            32_000,
            from = 2_000,
        ) { "new a" + ".a".repeat(it) }.check(::parseTime)
        listOf(".a", "[]")
            .forEach { link -> LinearTime(
                32_000,
                from = 2_000,
            ) { "let a: a" + link.repeat(it) }.check(::parseTime) }
    }

    /** Each call asks its place for a type, and the place reads its arguments. */
    @Test
    fun `nested calls have a type in linear time`() {
        val lib = """
            interface Op<T, R> { (x: T): R }
            declare function id<T>(x: T): T;
            declare function make<T, R>(f: (x: T) => R): Op<T, R>;
            declare function pipe<X>(a: number, b: Op<number, X>, c: Op<X, number>): Op<number, X>;
            declare function run<T, R>(x: T, f: (x: T) => R): R;
            """
            .trimIndent()
        listOf<(Int) -> String>(
            { n -> "id(".repeat(n) + "1" + ")".repeat(n) },
            { n -> "id({ a: ".repeat(n) + "1" + " })".repeat(n) },
            { n -> "run(1, x => ".repeat(n) + "x" + ")".repeat(n) },
            { n -> "make(x => ".repeat(n) + "x" + ")".repeat(n) },
            { n -> "pipe(1, make(x => x), ".repeat(n) + "make(x => x)" + ")".repeat(n) },
        ).forEach { code ->
            LinearTime(
                from = 12,
                size = 48,
            ) { "$lib\nconst a = ${code(it)};\na.b;" }.check { text ->
                val file = myFixture.configureByText("a.ts", text)
                cpuTime { assertNotEmpty(LiteCorpus.targets("a.ts", file)) }
            }
        }
    }

    override fun tearDown() {
        try {
            TsEnvironments
                .getInstance(project)
                .clearForTests()
        } finally {
            super.tearDown()
        }
    }

    @Test
    fun `type parameters that name the next one three times do not multiply the work`() {
        val parameters = (0..<40).joinToString { "T$it extends T${it + 1} | T${it + 1} | T${it + 1}" }
        val file = myFixture.configureByText(
            "a.ts",
            "function f<$parameters, T40>(a: T0) { a.b; }",
        )
        assertNotEmpty(LiteCorpus.targets("a.ts", file))
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, TsLanguage, "a.ts", code)
    }
}
