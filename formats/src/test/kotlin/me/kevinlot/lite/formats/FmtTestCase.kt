package me.kevinlot.lite.formats

import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.core.MarkedResolve
import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.cpuTime

/** Helpers shared by the tests of the formats: `<ref>` / `<def>` markers and token lists. */
abstract class FmtTestCase : BasePlatformTestCase() {
    protected val resolve: MarkedResolve
        get() {
            return MarkedResolve(
                myFixture,
                nameStart = { (it as? FmtWord)?.decl?.range?.startOffset },
                single = true,
            )
        }

    protected fun assertToken(
        tokens: List<FoundToken>,
        cat: Cat,
        text: String,
    ) {
        assertTrue(
            "no $cat '$text' in $tokens",
            tokens.any { it.cat == cat && it.text == text },
        )
    }

    /** `<ref>` resolves to `<def>`, or to the first file when no file has a `<def>`: a path. */
    protected fun check(vararg files: TestFile) {
        if (files.any { "<def>" in it.text }) {
            resolve.check(*files)
            return
        }
        resolve.toFile(files.first().path, *files)
    }

    /** [check] fails, with [message] in its error. */
    protected fun fails(
        message: String = "",
        check: () -> Unit,
    ) {
        assertThrows(
            AssertionError::class.java,
            message,
        ) { check() }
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
            .createEditorHighlighter(
                project,
                LightVirtualFile(name, type, text),
            )
        return cpuTime { highlighter.setText(text) }
    }

    /** [text] with `<def>` at the `|` of [def] and `<ref>` at the `^` of [ref]. */
    protected fun mark(
        text: String,
        def: String,
        ref: String,
    ): String {
        return markDef(markRef(text, ref), def)
    }

    /** [text] with `<def>` at the `|` of [def]. */
    protected fun markDef(
        text: String,
        def: String,
    ): String {
        return text.replaceFirst(
            def.replace("|", ""),
            def.replace("|", "<def>"),
        )
    }

    /** [text] with `<ref>` at the `^` of [ref]. */
    protected fun markRef(
        text: String,
        ref: String,
    ): String {
        return text.replaceFirst(
            ref.replace("^", ""),
            ref.replace("^", "<ref>"),
        )
    }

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
            assertEquals(
                "gap before ${lexer.tokenStart}",
                last,
                lexer.tokenStart,
            )
            out += FoundToken(
                (lexer.tokenType as? FmtToken)?.cat,
                text.substring(lexer.tokenStart, lexer.tokenEnd),
            )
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
