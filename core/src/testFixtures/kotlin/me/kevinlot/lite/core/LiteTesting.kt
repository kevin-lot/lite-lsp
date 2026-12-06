package me.kevinlot.lite.core

import com.intellij.lexer.Lexer
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue

/** A token: its type, its text, where it starts and the lexer's state there. */
data class LexedToken(
    val type: IElementType,
    val text: String,
    val start: Int,
    val state: Int,
)

/** The tokens [lexer] gives [text], lexed from [from] (state 0). */
fun lex(
    lexer: Lexer,
    text: String,
    from: Int = 0,
): List<LexedToken> {
    lexer.start(text, from, text.length, 0)
    return generateSequence {
        lexer.tokenType?.let { LexedToken(it, lexer.tokenText, lexer.tokenStart, lexer.state).also { lexer.advance() } }
    }
        .toList()
}

/**
 * The editor re-lexes from the nearest token whose state is 0: lexed again from each such token, [text] must give the
 * same tokens. Returns them, for the checks a language adds.
 */
fun assertRestartsAtState0(
    text: String,
    lexer: () -> Lexer,
): List<LexedToken> {
    val all = lex(lexer(), text)
    assertTrue("no token in state 0", all.any { it.state == 0 })
    all.forEachIndexed { i, token ->
        if (token.state == 0) {
            assertEquals("restart at ${token.start}", all.drop(i), lex(lexer(), text, token.start))
        }
    }
    return all
}

/** The tokens of [code] the [highlighter] colors, `text:KEY` with [prefix] left out of the key. */
fun lexed(
    highlighter: SyntaxHighlighter,
    code: String,
    prefix: String,
): String {
    return lex(highlighter.highlightingLexer, code)
        .mapNotNull { token ->
            highlighter.getTokenHighlights(token.type).firstOrNull()?.let { "${token.text}:${it.externalName.removePrefix(prefix)}" }
        }
        .joinToString(" ")
}

/** [code] opened as [name], which must have no syntax error. */
fun CodeInsightTestFixture.parses(
    name: String,
    code: String,
): PsiFile {
    val file = configureByText(name, code.trimIndent())
    assertNull(LiteCorpus.firstError(file, name))
    return file
}

/**
 * What the annotators color in [code] opened as [name], in order: `text:KEY` for the keys starting with [prefix] (left
 * out) and the [others] (kept whole, a key of an embedded language).
 */
fun CodeInsightTestFixture.annotated(
    name: String,
    code: String,
    prefix: String,
    vararg others: String,
): String {
    configureByText(name, code)
    return doHighlighting()
        .filter { it.forcedTextAttributesKey?.externalName?.let { key -> key.startsWith(prefix) || key in others } == true }
        .sortedBy { it.startOffset }
        .joinToString(" ") { "${it.text}:${it.forcedTextAttributesKey.externalName.removePrefix(prefix)}" }
}

/**
 * Marks a load of [key] as running in [loads], as a load that read the files before a change does. The function it gives
 * ends that load: a change that came meanwhile then starts the next load (SECURITY-REPORT.md, S31).
 */
fun runningLoad(
    loads: LiteLoads,
    key: String,
): () -> Unit {
    @Suppress("UNCHECKED_CAST")
    val running = LiteLoads::class.java.getDeclaredField("running").apply { isAccessible = true }.get(loads) as MutableSet<String>
    running += key
    val ended = LiteLoads::class.java.getDeclaredMethod("ended", String::class.java).apply { isAccessible = true }
    return { ended.invoke(loads, key) }
}
