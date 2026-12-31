package me.kevinlot.lite.python

import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.util.PsiTreeUtil
import java.io.File
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LibraryRoot
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.Percent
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
            skipped = setOf(
                "test",
                "tests",
                "__pycache__",
                "site-packages",
                "lib2to3",
            ),
        ) { it.extension == "py" }
        val report = CorpusReport("python corpus")
        files.forEach { report.file(LiteCorpus.psi(project, it) ?: return@forEach) }
        LiteCorpus.writeTargets("LITE_PYTHON_TARGETS", project, files)
        report.check(maxBroken = Percent(1))
    }

    /** LITE_PYTHON_PROJECT=<dir> (+ LITE_PYTHON_STDLIB): resolution rate of a whole project. */
    @Test
    fun `whole project`() {
        val dir = System
            .getenv("LITE_PYTHON_PROJECT")
            ?.let(::File)
            ?: return
        val stdlib = System.getenv("LITE_PYTHON_STDLIB")
        VfsRootAccess.allowRootAccess(
            testRootDisposable,
            dir.path,
            *listOfNotNull(stdlib).toTypedArray(),
        )
        val files = dir
            .walkTopDown()
            .filter { it.extension == "py" || it.name == "pyproject.toml" }
            .toList()
        val added = files.map { myFixture.addFileToProject(
            "proj/" + it.relativeTo(dir).path,
            it.readText(),
        ) }
        PyEnvironments
            .getInstance(project)
            .setForTests(PyProjectEnv(
                ProjectRoot("/src/proj"),
                listOfNotNull(stdlib?.let(::LibraryRoot)),
            ))
        val report = CorpusReport("python project")
        val sources = added.filterIsInstance<PyFile>()
        sources.forEach { report.file(it) }
        sources
            .flatMap { PsiTreeUtil.findChildrenOfType(it, PyReferenceExpr::class.java) }
            .forEach { report.name(
                it,
                it.reference?.resolve() != null,
                text = it.referencedName.orEmpty(),
            ) }
        report.check()
    }
}
