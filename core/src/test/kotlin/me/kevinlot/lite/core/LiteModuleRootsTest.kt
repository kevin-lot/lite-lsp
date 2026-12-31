package me.kevinlot.lite.core

import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class LiteModuleRootsTest : BasePlatformTestCase() {
    private val index: ProjectFileIndex
        get() {
            return ProjectFileIndex.getInstance(project)
        }

    @Test
    fun `a folder of a build output without manifest is not excluded`() {
        // playground/build holds the Makefile's common.mk: `build/` is only out next to a manifest that says so
        val mk = myFixture
            .addFileToProject("s/build/common.mk", "")
            .virtualFile
        myFixture.addFileToProject("s/app/build.txt", "")
        myFixture.addFileToProject("s/app/out/a.txt", "")
        withRoots(
            "s",
        ) { assertFalse(index.isExcluded(mk)) }
    }

    @Test
    fun `a manifest inside a dependency or a build output gives no root`() {
        // a crate packaged by `cargo package` into target/, a dependency under node_modules (the platform excludes it
        // already)
        myFixture.addFileToProject("t/target/package/dep/build.txt", "")
        val dep = myFixture
            .addFileToProject("t/target/package/dep/out/a.txt", "")
            .virtualFile
        assertFalse(index.isExcluded(dep))
        withRoots(
            "t",
        ) { assertFalse(index.isExcluded(dep)) }
    }

    @Test
    fun `a root marked by hand is kept as it is`() {
        myFixture.addFileToProject("r/build.txt", "")
        val code = myFixture
            .addFileToProject("r/src/a.txt", "")
            .virtualFile
        val dir = myFixture.findFileInTempDir("r")
        PsiTestUtil.addSourceRoot(module, code.parent, true)
        withRoots(
            "r",
        ) {
            assertTrue(
                "still a test root",
                index.isInTestSourceContent(code),
            )
            assertEmpty(LiteModuleRoots.plan(project, TxtManifests()).filter { it.root.dir.path.startsWith(dir.path) })
        }
    }

    @Test
    fun `folders that do not exist give no root`() {
        val manifest = myFixture
            .addFileToProject("q/build.txt", "")
            .virtualFile
        myFixture.addFileToProject("q/src/a.txt", "")
        assertEquals(
            listOf("SOURCE src"),
            TxtManifests().rootsBelow(manifest),
        )
    }

    @Test
    fun `package roots of generated code`() {
        myFixture.addFileToProject(
            "g/generated/parser/me/x/P.java",
            "// header\npackage me.x;\nclass P {}",
        )
        myFixture.addFileToProject(
            "g/generated/lexer/me/y/_L.java",
            "package me.y;\nclass _L {}",
        )
        myFixture.addFileToProject("g/generated/flat/F.java", "class F {}")
        val dir = myFixture.findFileInTempDir("g/generated")
        assertEquals(
            listOf("flat", "lexer", "parser"),
            LiteModuleRoots.packageRoots(dir).map { it.path.removePrefix(dir.path + "/") }.sorted(),
        )
    }

    @Test
    fun `roots of a manifest are added`() {
        myFixture.addFileToProject("p/build.txt", "")
        val code = myFixture
            .addFileToProject("p/src/a.txt", "")
            .virtualFile
        val test = myFixture
            .addFileToProject("p/test/a.txt", "")
            .virtualFile
        val data = myFixture
            .addFileToProject("p/data/a.txt", "")
            .virtualFile
        val out = myFixture
            .addFileToProject("p/out/a.txt", "")
            .virtualFile
        withRoots(
            "p",
        ) {
            assertTrue(index.isInSourceContent(code) && !index.isInTestSourceContent(code))
            assertTrue(index.isInTestSourceContent(test))
            assertTrue(index.isInSourceContent(data))
            assertTrue(index.isExcluded(out))
        }
    }

    @Test
    fun `source sets of a JVM build`() {
        listOf(
            "main/kotlin",
            "main/java",
            "main/resources",
            "test/kotlin",
            "test/resources",
            "integrationTest/java",
            "upstream/java",
            "main/docs",
        )
            .forEach { myFixture.addFileToProject("j/src/$it/a.txt", "") }
        val dir = myFixture.findFileInTempDir("j")
        val roots = LiteModuleRoots
            .sourceSets(dir, setOf("java", "kotlin"))
            .all()
            .map { "${it.kind} ${it.dir.path.removePrefix(dir.path + "/")}" }
            .sorted()
        assertEquals(
            listOf(
                "RESOURCE src/main/resources",
                "SOURCE src/main/java",
                "SOURCE src/main/kotlin",
                "SOURCE src/upstream/java",
                "TEST src/integrationTest/java",
                "TEST src/test/kotlin",
                "TEST_RESOURCE src/test/resources",
            ),
            roots,
        )
    }

    private fun withRoots(
        base: String,
        check: (VirtualFile) -> Unit,
    ) {
        val dir = myFixture
            .tempDirFixture
            .findOrCreateDir(base)
        try {
            LiteModuleRoots.update(project, TxtManifests())
            check(dir)
        } finally {
            removeRootsBelow(module, dir)
        }
    }

    /** A build whose manifest is `build.txt`: `src/` its code, `test/` its tests, `data/` its resources, `out/` out. */
    private class TxtManifests : BuildManifests() {
        override val manifests = setOf("build.txt")

        override fun rootsOf(manifest: VirtualFile): ModuleRoots {
            val dir = manifest.parent
            return ModuleRoots(
                excluded = dir.dirs("out"),
                resources = dir.dirs("data"),
                sources = dir.dirs("src"),
                tests = dir.dirs("test"),
            )
        }
    }
}
