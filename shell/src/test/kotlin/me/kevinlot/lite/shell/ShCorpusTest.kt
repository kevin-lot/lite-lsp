package me.kevinlot.lite.shell

import com.intellij.psi.PsiFileFactory
import me.kevinlot.lite.core.LiteCorpus
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Real files (read-only, optional: the LITE_* variables). */
@RunWith(JUnit4::class)
class ShCorpusTest : ShTestCase() {
    @Test
    fun `a script without extension is recognised by its shebang, fish is not shell`() {
        assertTrue(myFixture.configureByText("deploy", "#!/usr/bin/env bash\necho hi\n") is ShFile)
        assertFalse(myFixture.configureByText("greet", "#!/usr/bin/env fish\necho hi\n") is ShFile)
    }

    /**
     * LITE_SH_CORPUS=<dir:dir>: every shell script (by extension or `#!` line) must parse. `LITE_SH_TARGETS=<file>` writes
     * every reference with its targets, to compare two versions with `diff`.
     */
    @Test
    fun `corpus parses`() {
        val dirs = LiteCorpus.dirs("LITE_SH_CORPUS", testRootDisposable) ?: return
        val shebang = Regex("^#!\\s*\\S*(/|env\\s+)(ba|z|da|k)?sh\\b")
        val files = LiteCorpus.files(
            dirs,
        ) { f ->
            f.extension in setOf("sh", "bash", "zsh") ||
                f.name in setOf(".zshrc", ".bashrc") ||
                runCatching { f.bufferedReader().use { it.readLine() } }.getOrNull()?.let { shebang.containsMatchIn(it) } == true
        }
        // a script without extension is not a shell file to the VFS: read from its text
        val scripts = files.mapNotNull { f ->
            runCatching { f.readText() }.getOrNull()?.let {
                f.path to PsiFileFactory.getInstance(project).createFileFromText("x.sh", ShFileType, it)
            }
        }
        val broken = scripts.mapNotNull { (path, psi) -> LiteCorpus.firstError(psi, path) }
        val targets = scripts.flatMap { (path, psi) -> LiteCorpus.targets(path, psi) }
        LiteCorpus.writeTargets("LITE_SH_TARGETS") { targets }
        println(
            "shell corpus: ${files.size - broken.size}/${files.size} files without errors, ${targets.count {
                !it.endsWith(" -> ")
            }}/${targets.size} references resolved\n" +
                broken.take(30).joinToString("\n"),
        )
        assertTrue(broken.size * 100 <= files.size * 2)
    }
}
