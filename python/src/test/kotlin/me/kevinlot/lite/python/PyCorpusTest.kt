package me.kevinlot.lite.python

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.ProjectRoot
import me.kevinlot.lite.python.PyFile
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class PyCorpusTest : PyTestCase() {
    /** LITE_PYTHON_CORPUS=<dir>: every .py must parse. */
    @Test
    fun `corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_PYTHON_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            maxBytes = Long.MAX_VALUE,
            skipped = setOf("test", "tests", "__pycache__", "site-packages", "lib2to3"),
        ) { it.extension == "py" }
        val broken = LiteCorpus.firstErrors(project, files)
        LiteCorpus.writeTargets("LITE_PYTHON_TARGETS", project, files)
        println("python corpus: ${files.size - broken.size}/${files.size} files without errors\n" + broken.take(15).joinToString("\n"))
        assertTrue(broken.size * 100 <= files.size)
    }

    /** LITE_PYTHON_PROJECT=<dir> (+ LITE_PYTHON_STDLIB): resolution rate of a whole project. */
    @Test
    fun `whole project`() {
        val dir = System
            .getenv("LITE_PYTHON_PROJECT")
            ?.let(::File)
            ?: return
        val stdlib = System.getenv("LITE_PYTHON_STDLIB")
        VfsRootAccess.allowRootAccess(testRootDisposable, dir.path, *listOfNotNull(stdlib).toTypedArray())
        val files = dir
            .walkTopDown()
            .filter { it.extension == "py" || it.name == "pyproject.toml" }
            .toList()
        val added = files.map { myFixture.addFileToProject("proj/" + it.relativeTo(dir).path, it.readText()) }
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv(ProjectRoot("/src/proj"), listOfNotNull(stdlib?.let(::LibraryRoot))))
        var total = 0
        val unresolved = mutableMapOf<String, Int>()
        added
            .filter { it is PyFile }
            .forEach { f ->
                PsiTreeUtil
                    .findChildrenOfType(f, PyReferenceExpr::class.java)
                    .forEach { r ->
                        total++
                        if (r.reference?.resolve() == null) unresolved.merge(r.referencedName.orEmpty(), 1, Int::plus)
                    }
            }
        println(
            "PYPROJECT ${total - unresolved.values.sum()}/$total resolved; unresolved: "
            + unresolved.entries.sortedByDescending { it.value }.joinToString { "${it.key}×${it.value}" },
        )
    }
}
