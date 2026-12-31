package me.kevinlot.lite.python

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.core.attachedLibraries
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** The libraries that the IDE gets for the loaded projects. */
@RunWith(JUnit4::class)
class PyLibrariesTest : BasePlatformTestCase() {
    override fun tearDown() {
        try {
            PyEnvironments
                .getInstance(project)
                .clearForTests()
        } finally {
            super.tearDown()
        }
    }

    @Test
    fun `two projects share one standard library`() {
        val base = FileUtil.createTempDirectory("lite", null)
        val roots = listOf("a", "stdlib", "b").map { File(base, it).apply { mkdirs() } }
        val (a, stdlib, b) = roots.map { LibraryRoot(it.path) }
        val envs = PyEnvironments.getInstance(project)
        envs.setForTests(PyProjectEnv(
            ProjectRoot("/p/a"),
            listOf(a, stdlib, LibraryRoot("/lite-gone")),
        ))
        envs.setForTests(PyProjectEnv(
            ProjectRoot("/p/b"),
            listOf(b, stdlib),
        ))
        val files = roots.map { VfsUtil.findFileByIoFile(it, true) ?: error("no folder at $it") }
        val library = attachedLibraries(project).single()
        assertEquals(
            "Python interpreter",
            library.presentableText,
        )
        assertSameElements(library.sourceRoots, files)
        assertEmpty(library.binaryRoots)
    }
}
