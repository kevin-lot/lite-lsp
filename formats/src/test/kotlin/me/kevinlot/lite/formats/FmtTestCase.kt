package me.kevinlot.lite.formats

import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.lang.management.ManagementFactory
import me.kevinlot.lite.core.TestFile

/** Helpers shared by the tests of the formats: `<ref>` / `<def>` markers and token lists. */
abstract class FmtTestCase : BasePlatformTestCase() {
    protected fun assertToken(
        tokens: List<FoundToken>,
        cat: Cat,
        text: String,
    ) = assertTrue("no $cat '$text' in $tokens", tokens.any { it.cat == cat && it.text == text })

    /** <ref> resolves to <def> (or to the first file when it has no <def>: a path). */
    protected fun check(vararg files: TestFile) {
        var refFile: String? = null
        var refOffset = -1
        var defFile: String? = null
        var defOffset = -1
        for ((path, raw) in files) {
            var text = raw.trimIndent()
            val d = text.indexOf("<def>")
            if (d >= 0) {
                defFile = path
                defOffset = d
                text = text.removeRange(d, d + 5)
            }
            val r = text.indexOf("<ref>")
            if (r >= 0) {
                refFile = path
                refOffset = r
                text = text.removeRange(r, r + 5)
                if (defFile == path && defOffset > r) {
                    defOffset -= 5
                }
            }
            myFixture.addFileToProject(path, text)
        }
        val file = myFixture.configureFromTempProjectFile(refFile!!)
        val refs = generateSequence(file.findElementAt(refOffset)) { it.parent }
            .takeWhile { it !is PsiFile }
            .flatMap { e ->
                e
                    .references
                    .filter { it.rangeInElement.shiftRight(e.textRange.startOffset).containsOffset(refOffset) }
                    .asSequence()
            }
            .toList()
        assertFalse("no reference at <ref>", refs.isEmpty())
        val targets = refs.mapNotNull { it.resolve() }
        assertTrue(
            "resolved to ${targets.map { "${it.containingFile?.name}:${it.textOffset} ${it.text.take(30)}" }}",
            targets.any { t ->
                if (t is com.intellij.psi.PsiFileSystemItem) {
                    val expected = defFile ?: files.first().path
                    // a folder: the one holding the expected file
                    return@any when (t) {
                        is com.intellij.psi.PsiDirectory -> "/src/$expected".startsWith(t.virtualFile.path + "/")
                        else -> t.virtualFile.path.endsWith(expected)
                    }
                }
                val off = (t as? FmtWord)?.decl?.range?.startOffset ?: t.textOffset
                (t.containingFile?.virtualFile?.path ?: "").endsWith(defFile!!) && off == defOffset
            },
        )
    }

    /** CPU time of the editor lexer on [text], in ms. */
    @IgnorableReturnValue
    protected fun lex(
        name: String,
        text: String,
    ): Long {
        val type = FileTypeManager
            .getInstance()
            .getFileTypeByFileName(name)
        val highlighter = EditorHighlighterFactory
            .getInstance()
            .createEditorHighlighter(project, LightVirtualFile(name, type, text))
        val threads = ManagementFactory.getThreadMXBean()
        val start = threads.currentThreadCpuTime
        highlighter.setText(text)
        return (threads.currentThreadCpuTime - start) / 1_000_000
    }

    /** [text] with `<def>` at the `|` of [def] and `<ref>` at the `^` of [ref]. */
    protected fun mark(
        text: String,
        def: String,
        ref: String,
    ) = text.replaceFirst(ref.replace("^", ""), ref.replace("^", "<ref>")).replaceFirst(def.replace("|", ""), def.replace("|", "<def>"))

    protected fun tokens(
        name: String,
        text: String,
    ): List<FoundToken> {
        val format = (myFixture.configureByText(name, text) as FmtFile).format
        val lexer = format.lexer()
        lexer.start(text)
        val out = mutableListOf<FoundToken>()
        var last = 0
        while (lexer.tokenType != null) {
            assertEquals("gap before ${lexer.tokenStart}", last, lexer.tokenStart)
            out += FoundToken((lexer.tokenType as? FmtToken)?.cat, text.substring(lexer.tokenStart, lexer.tokenEnd))
            last = lexer.tokenEnd
            lexer.advance()
        }
        assertEquals(text.length, last)
        return out.filter { it.text.isNotBlank() }
    }
}

/** A token that the lexer of a format gives: its [text], and its [cat], null for a token without one. */
data class FoundToken(
    val cat: Cat?,
    val text: String,
)
