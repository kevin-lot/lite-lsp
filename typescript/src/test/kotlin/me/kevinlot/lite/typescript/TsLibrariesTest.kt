package me.kevinlot.lite.typescript

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LinearTime
import me.kevinlot.lite.core.LiteLibrary
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.attachedLibraries
import me.kevinlot.lite.core.cpuTime
import me.kevinlot.lite.typescript.resolve.TsEnvironments
import me.kevinlot.lite.typescript.resolve.TsProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The libraries that the IDE gets for the loaded projects. */
@RunWith(JUnit4::class)
class TsLibrariesTest : BasePlatformTestCase() {
    @Test
    fun `a text or a comment that is not closed takes a linear time`() {
        listOf("\\\"", "/*").forEach { part ->
            LinearTime(400_000) { "\"" + part.repeat(it / 2) }
                .check { code -> cpuTime { val _ = TsEnvironments.parseJson(code) } }
            LinearTime(400_000) { part.repeat(it / 2) }
                .check { code -> cpuTime { val _ = TsEnvironments.parseJson(code) } }
        }
    }

    @Test
    fun `a trailing comma goes away, but not in a text`() {
        val code = "{ // it's, }\n  \"a\": \",] ,}\", /* c, */ \"b\": [1, 2, // two\n ],\n}"
        val json = when (val parsed = TsEnvironments.parseJson(code)) {
            is Outcome.Err -> error("no JSON in $code")
            is Outcome.Ok -> parsed.value
        }
        assertEquals(",] ,}", json["a"].asString)
        assertEquals(2, json["b"].asJsonArray.size())
    }

    @Test
    fun `packages and the TypeScript library are apart, each with what it leaves out`() {
        val base = FileUtil.createTempDirectory("lite", null)
        File(base, "pkg/node_modules").mkdirs()
        File(base, "pkg/a.js").writeText("")
        File(base, "lib").mkdirs()
        File(base, "lib/lib.d.ts").writeText("")
        File(base, "lib/tsc.js").writeText("")
        val packages = listOf(
            LibraryRoot("$base/pkg"),
            LibraryRoot("/lite-gone"),
        )
        val envs = TsEnvironments.getInstance(project)
        // two projects with the same libraries
        for (root in listOf("/p/a", "/p/b")) envs.setForTests(TsProjectEnv(
            ProjectRoot(root),
            packages,
            LibraryRoot("$base/lib"),
        ))
        val folder = VfsUtil.findFileByIoFile(base, true) ?: error("no folder at $base")
        VfsUtil.markDirtyAndRefresh(false, true, true, folder)

        fun file(path: String): VirtualFile {
            return folder.findFileByRelativePath(path) ?: error("no file at $path")
        }
        val attached = attachedLibraries(project)
        assertEquals(
            listOf(
                LiteLibrary("node_modules", listOf(file("pkg"))),
                LiteLibrary(
                    "TypeScript library",
                    listOf(file("lib")),
                ),
            ),
            attached,
        )
        val (dependencies, typescript) = attached.map { it.unitedExcludeCondition ?: error("${it.presentableText} excludes nothing") }
        assertTrue(dependencies.value(file("pkg/node_modules")))
        assertFalse(dependencies.value(file("pkg/a.js")))
        assertTrue(typescript.value(file("lib/tsc.js")))
        assertFalse(typescript.value(file("lib/lib.d.ts")))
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
}
