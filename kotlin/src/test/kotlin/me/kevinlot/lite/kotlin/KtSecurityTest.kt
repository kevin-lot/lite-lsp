package me.kevinlot.lite.kotlin

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import me.kevinlot.lite.core.Coordinates
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.MavenArtifact
import me.kevinlot.lite.core.MavenGroup
import me.kevinlot.lite.core.MavenVersion
import me.kevinlot.lite.core.parseTime
import me.kevinlot.lite.kotlin.gradle.GradleProjects
import org.jetbrains.org.objectweb.asm.ClassWriter
import org.jetbrains.org.objectweb.asm.Opcodes
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** A hostile file must not freeze the IDE, overflow the stack or read a file out of the Gradle cache. */
@RunWith(JUnit4::class)
class KtSecurityTest : BasePlatformTestCase() {
    private companion object {
        val OPENINGS = listOf(
            "!",
            "\"\${",
            "(",
            "@A(",
            "@A\n",
            "[",
            "a(",
            "a + ",
            "a < ",
            "a = ",
            "a@ ",
            "a@{ ",
            "class A { ",
            "class A : B by ",
            "do ",
            "for (a in ",
            "fun a(b: (",
            "fun a() { ",
            "if (a) ",
            "if (a) b else ",
            "object : A { ",
            "try { ",
            "val a: A<",
            "val a: A.(",
            "val a: @A ",
            "when (a) { b -> ",
            "{ ",
            "{ a, ",
            "{ a: (",
        )
    }

    @Test
    fun `a class of a jar that extends itself does not overflow the stack`() {
        val bytes = ClassWriter(0).run {
            visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC,
                "x/Loop",
                null,
                "x/Loop",
                null,
            )
            visitEnd()
            toByteArray()
        }
        val jar = File(
            FileUtil.createTempDirectory("lite", null, true),
            "loop.jar",
        )
        ZipOutputStream(jar.outputStream()).use {
            it.putNextEntry(ZipEntry("x/Loop.class"))
            it.write(bytes)
        }
        VfsRootAccess.allowRootAccess(testRootDisposable, jar.parent)
        GradleProjects
            .getInstance(project)
            .setJarsForTests(listOf(jar))
        val code = "fun f(a: x.Loop) = a.nope()"
        val file = myFixture.configureByText("a.kt", code)
        val type = file.findReferenceAt(code.indexOf("Loop")) as PsiPolyVariantReference
        assertNotNull(type.resolve())
        val member = file.findReferenceAt(code.indexOf("nope")) as PsiPolyVariantReference
        assertNull(member.resolve())
    }

    /** `libs.a.a.…` must not overflow the stack of the resolver or of the catalog accessor regex. */
    @Test
    fun `a long catalog accessor does not overflow the stack`() {
        myFixture.addFileToProject(
            "gradle/libs.versions.toml",
            "[libraries]\nb = \"org.x:b:1\"\n",
        )
        val script = "val v = libs" + ".a".repeat(10_000) + ".b\n"
        myFixture.configureFromExistingVirtualFile(myFixture.addFileToProject("build.gradle.kts", script).virtualFile)
        val reference = myFixture.file.findReferenceAt(script.lastIndexOf('b')) as PsiPolyVariantReference
        assertNotNull(reference.multiResolve(false))
    }

    @Test
    fun `a long chain of aliases does not overflow the stack`() {
        val aliases = (0..<3_000).joinToString("\n") { "typealias A$it = A${it + 1}" }
        val file = myFixture.configureByText(
            "a.kt",
            "$aliases\nfun f(a: A0) { a.b() }",
        )
        assertNotEmpty(LiteCorpus.targets("a.kt", file))
    }

    @Test
    fun `a part of the coordinates is one folder name`() {
        for (path in listOf("..", "a/b", "a\\b")) {
            assertNull(path, MavenGroup.parseOrNull(path))
            assertNull(path, MavenArtifact.parseOrNull(path))
            assertNull(path, MavenVersion.parseOrNull(path))
        }
        assertEquals(
            MavenGroup("org.x"),
            MavenGroup.parseOrNull("org.x"),
        )
    }

    /** A type that names itself: the editor meets it while the user types. */
    @Test
    fun `a type that names itself does not overflow the stack`() {
        val codes = listOf(
            "class A : A() { fun f() { b() } }",
            "fun <T : T> f(a: T) { a.b() }",
            "fun <T : U, U : T> f(a: T) { a.b() }",
            "interface A : B\ninterface B : A\nfun f(a: A) { a.b() }",
            "typealias A = A\nfun f(a: A) { a.b() }",
            "typealias A = B\ntypealias B = A\nfun f(a: A) { a.b() }",
            "typealias A<T> = A<A<T>>\nfun f(a: A<Int>) { a.b() }",
        )
        codes.forEach { code ->
            val file = myFixture.configureByText("a.kt", code)
            assertNotEmpty(LiteCorpus.targets("a.kt", file))
        }
    }

    @Test
    fun `a value that calls itself does not overflow the stack`() {
        listOf(
            "class A(val invoke: A) { fun f() = <caret>invoke() }",
            "class A(val invoke: B)\nclass B(val invoke: A) { fun f(a: A) = a.<caret>invoke() }",
            "class A(val invoke: A)\nclass B(val a: A) { fun f() = <caret>a() }",
        ).forEach { code ->
            myFixture.configureByText("a.kt", code)
            val reference = myFixture.getReferenceAtCaretPosition() as? PsiPolyVariantReference
            assertEquals(
                code,
                0,
                reference?.multiResolve(false)?.size,
            )
        }
    }

    /** Each alias doubles the size of the type: without a limit, to compare two types never ends. */
    @Test
    fun `aliases that double their argument give an unknown type`() {
        val aliases = (1..<40).joinToString(
            "\n",
        ) { "typealias A$it<T> = A${it - 1}<Pair<T, T>>" }
        val file = myFixture.configureByText(
            "a.kt",
            "class Pair<A, B>\ntypealias A0<T> = Array<T>\n$aliases\n"
            + "fun Pair<Int, Int>.b() {}\nfun f(a: A39<Int>) { a.b() }",
        )
        assertNotEmpty(LiteCorpus.targets("a.kt", file))
    }

    @Test
    fun `aliases that name the next one two times do not double the work`() {
        val aliases = (0..<40).joinToString(
            "\n",
        ) { "typealias A$it = Pair<A${it + 1}, A${it + 1}>" }
        val file = myFixture.configureByText(
            "a.kt",
            "$aliases\nfun f(a: A0) { a.b() }",
        )
        assertNotEmpty(LiteCorpus.targets("a.kt", file))
    }

    @Test
    fun `brackets that are not closed parse in linear time`() {
        OPENINGS.forEach { open -> LinearTime(8_000, from = 2_000) { open.repeat(it) }.check(::parseTime) }
    }

    @Test
    fun `coordinates never leave the gradle cache`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val home = File(base, "gradle").apply { mkdirs() }
        File(base, "outside/a/1/hash").mkdirs()
        File(base, "outside/a/1/hash/a-1.jar").writeText("")
        File(
            home,
            "caches/modules-2/files-2.1/org.x/a/1/hash",
        ).mkdirs()
        File(
            home,
            "caches/modules-2/files-2.1/org.x/a/1/hash/a-1.jar",
        ).writeText("")
        val inside = Coordinates(
            MavenGroup("org.x"),
            MavenArtifact("a"),
            MavenVersion("1"),
        )
        assertNotNull(GradleProjects.cachedJar(inside, home))
        assertThrows(
            IllegalArgumentException::class.java,
        ) { val _ = MavenGroup("../../../../outside") }
        val script = File(base, "build.gradle.kts")
        script.writeText("dependencies { implementation(\"../../../../outside:a:1\") }\n")
        assertEmpty(GradleProjects.jarsFor(script, home))
    }

    @Test
    fun `deep code does not overflow the stack`() {
        OPENINGS.forEach { open ->
            val file = myFixture.configureByText("a.kt", open.repeat(5_000))
            assertEquals(
                open,
                5_000 * open.length,
                file.textLength,
            )
        }
    }

    @Test
    fun `long chains parse in linear time`() {
        listOf(" + a", ".a", "(b)", "[c]").forEach { link ->
            LinearTime(
                32_000,
                from = 2_000,
            ) { "fun f() { a" + link.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `long lists parse in linear time`() {
        listOf(
            "a, ",
            "a\n",
            "@A ",
            "$",
            "\"$",
            "/*",
            "`",
            "data ",
            "val a = 1\n",
            "\n",
        ).forEach { item ->
            LinearTime(
                8_000,
                from = 2_000,
            ) { "fun f() { g(" + item.repeat(it) }.check(::parseTime)
            LinearTime(8_000, from = 2_000) { item.repeat(it) }.check(::parseTime)
        }
    }

    @Test
    fun `many dollars before a string parse in linear time`() {
        LinearTime(
            32_000,
        ) { "$".repeat(it) + "\"" + "$".repeat(it - 1) + "a".repeat(it) }.check(::parseTime)
    }

    private fun parseTime(code: String): Long {
        return parseTime(project, KtLanguage, "a.kt", code)
    }
}
