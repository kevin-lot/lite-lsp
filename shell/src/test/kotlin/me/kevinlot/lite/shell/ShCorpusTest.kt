package me.kevinlot.lite.shell

import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.LiteCorpus
import me.kevinlot.lite.core.Percent
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class ShCorpusTest : ShTestCase() {
    @Test
    fun `a script without extension is recognised by its shebang, fish is not shell`() {
        assertTrue(myFixture.configureByText(
            "deploy",
            "#!/usr/bin/env bash\necho hi\n",
        ) is ShFile)
        assertFalse(myFixture.configureByText(
            "greet",
            "#!/usr/bin/env fish\necho hi\n",
        ) is ShFile)
    }

    /**
     * LITE_SH_CORPUS=<dir:dir>: every shell script (by extension or `#!` line) must parse. `LITE_SH_TARGETS=<file>`
     * writes every reference with its targets, to compare two versions with `diff`.
     */
    @Test
    fun `corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_SH_CORPUS", testRootDisposable) ?: return
        val shebang = Regex("^#!\\s*\\S*(/|env\\s+)(ba|z|da|k)?sh\\b")
        val files = LiteCorpus.files(
            dirs,
        ) { f ->
            f.extension in setOf("sh", "bash", "zsh")
                || f.name in setOf(".zshrc", ".bashrc")
                || (f.canRead() && f.bufferedReader().use { it.readLine() }?.let { shebang.containsMatchIn(it) } == true)
        }
        // a script without extension is not a shell file to the VFS: read from its text
        val scripts = files.map { f -> f.path to PsiFileFactory.getInstance(project).createFileFromText(
            "x.sh",
            ShFileType,
            f.readText(),
        ) }
        val report = CorpusReport("shell corpus")
        for ((path, psi) in scripts) {
            report.file(psi, path = path)
            PsiTreeUtil
                .collectElements(psi) { true }
                .flatMap { it.references.toList() }
                .filterIsInstance<PsiPolyVariantReference>()
                .forEach { report.reference(it, path = path) }
        }
        LiteCorpus.writeTargets(
            "LITE_SH_TARGETS",
        ) { scripts.flatMap { (path, psi) -> LiteCorpus.targets(path, psi) } }
        report.check(maxBroken = Percent(2))
    }
}
