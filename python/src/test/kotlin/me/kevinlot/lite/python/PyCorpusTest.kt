package me.kevinlot.lite.python

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.python.parser.PyFile
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.resolve.PyEnvironments
import me.kevinlot.lite.python.resolve.PyProjectEnv
import java.io.File

/** Real files (read-only, optional: the LITE_* variables). */
class PyCorpusTest : PyTestCase() {
    /** LITE_PYTHON_CORPUS=<dir>: every .py must parse. */
    fun `test corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_PYTHON_CORPUS", testRootDisposable) ?: return
        val files = LiteCorpus.files(
            dirs,
            skipped = setOf("test", "tests", "__pycache__", "site-packages", "lib2to3"),
            maxBytes = Long.MAX_VALUE,
        ) {
            it.extension ==
                "py"
        }
        val broken = files.mapNotNull { f -> LiteCorpus.psi(project, f)?.let { LiteCorpus.firstError(it) } }
        LiteCorpus.writeTargets("LITE_PYTHON_TARGETS") {
            files.flatMap { f ->
                LiteCorpus.psi(project, f)?.let { LiteCorpus.targets(f.path, it) }.orEmpty()
            }
        }
        println("python corpus: ${files.size - broken.size}/${files.size} files without errors\n" + broken.take(15).joinToString("\n"))
        assertTrue(broken.size * 100 <= files.size)
    }

    /** LITE_PYTHON_PROJECT=<dir> (+ LITE_PYTHON_STDLIB): resolution rate of a whole project. */
    fun `test whole project`() {
        val dir = System.getenv("LITE_PYTHON_PROJECT")?.let(::File) ?: return
        val stdlib = System.getenv("LITE_PYTHON_STDLIB")
        VfsRootAccess.allowRootAccess(testRootDisposable, dir.path, *listOfNotNull(stdlib).toTypedArray())
        val files = dir.walkTopDown().filter { it.extension == "py" || it.name == "pyproject.toml" }.toList()
        val added = files.map { myFixture.addFileToProject("proj/" + it.relativeTo(dir).path, it.readText()) }
        PyEnvironments
            .getInstance(
                project,
            )
            .setForTests(PyProjectEnv("/src/proj", listOf("/src/proj", "/src/proj/src"), listOfNotNull(stdlib)))
        var total = 0
        val unresolved = mutableMapOf<String, Int>()
        added.filter { it is PyFile }.forEach { f ->
            PsiTreeUtil.findChildrenOfType(f, PyReferenceExpr::class.java).forEach { r ->
                total++
                if (r.reference?.resolve() == null) unresolved.merge(r.referencedName.orEmpty(), 1, Int::plus)
            }
        }
        println(
            "PYPROJECT ${total - unresolved.values.sum()}/$total resolved; unresolved: " +
                unresolved.entries.sortedByDescending { it.value }.joinToString { "${it.key}×${it.value}" },
        )
    }
}
