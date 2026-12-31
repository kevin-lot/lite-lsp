package me.kevinlot.lite.core

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

/** No language of Lite has a longer one than `>>>=`. */
private const val LONGEST_OPERATOR = 4

/**
 * The buffer and the position of a hand-written lexer: a language only writes [next].
 * A lexer that keeps more than its position also gives [stateHere] and [reset].
 */
abstract class LiteLexer : LexerBase() {
    protected var buf: CharSequence = ""
    protected var end = 0
    protected var pos = 0
    protected var start = 0
    private var state = 0
    private var type: IElementType? = null

    /** Reads the token at [pos], which is before [end], and moves [pos] after it. */
    protected abstract fun next(): IElementType

    final override fun advance() {
        start = pos
        state = stateHere()
        type = if (pos < end) next() else null
    }

    final override fun getBufferEnd(): Int {
        return end
    }

    final override fun getBufferSequence(): CharSequence {
        return buf
    }

    final override fun getState(): Int {
        return state
    }

    final override fun getTokenEnd(): Int {
        return pos
    }

    final override fun getTokenStart(): Int {
        return start
    }

    final override fun getTokenType(): IElementType? {
        return type
    }

    final override fun start(
        buffer: CharSequence,
        startOffset: Int,
        endOffset: Int,
        initialState: Int,
    ) {
        buf = buffer
        end = endOffset
        pos = startOffset
        reset(initialState)
        advance()
    }

    /** The character at the offset [i], or `\u0000` after the end. */
    protected fun at(i: Int): Char {
        return if (i < end) buf[i] else '\u0000'
    }

    /** The character [i] after the position, or `\u0000` after the end. */
    protected fun ch(i: Int = 0): Char {
        return at(pos + i)
    }

    protected fun matches(
        i: Int,
        text: String,
    ): Boolean {
        return i + text.length <= end && buf.startsWith(text, i)
    }

    /**
     * Reads `1`, `1_000`, `.5`, `1e-3` or `0xFF`, then one of the [suffixes]. [radixes] are the letters after `0`.
     * With [endsWithDot], `1.` is a number too.
     */
    protected fun number(
        radixes: String,
        suffixes: String = "",
        endsWithDot: Boolean = false,
    ) {
        if (ch() == '0' && ch(1).lowercaseChar() in radixes) {
            pos += 2
            skipWhile { it.isLetterOrDigit() || it == '_' }
            return
        }
        skipDigits()
        if (ch() == '.' && (endsWithDot || ch(1).isDigit())) {
            pos++
            skipDigits()
        }
        val sign = if (ch(1) == '+' || ch(1) == '-') 1 else 0
        if (ch().lowercaseChar() == 'e' && ch(1 + sign).isDigit()) {
            pos += 1 + sign
            skipDigits()
        }
        if (ch() in suffixes && !ch(1).isLetterOrDigit()) pos++
    }

    /** Reads the longest of the [operators] at the position, or one bad character. */
    protected fun operator(operators: Map<String, IElementType>): IElementType {
        for (length in minOf(end - pos, LONGEST_OPERATOR) downTo 1) {
            val token = operators[buf.subSequence(pos, pos + length).toString()] ?: continue
            pos += length
            return token
        }
        pos++
        return TokenType.BAD_CHARACTER
    }

    /** Clears what a lexer keeps between two tokens: the editor restarts it anywhere in the file, in state 0. */
    protected open fun reset(initialState: Int) {}

    protected fun skipLine() {
        skipWhile { it != '\n' }
    }

    /** Moves after the block comment at the position. It can contain other ones. */
    protected fun skipNestedComment() {
        var depth = 0
        do {
            when {
                matches(pos, "/*") -> {
                    depth++
                    pos += 2
                }
                matches(pos, "*/") -> {
                    depth--
                    pos += 2
                }
                else -> pos++
            }
        } while (pos < end && depth > 0)
    }

    /** Moves after the next [close], or to the end of the file. */
    protected fun skipPast(close: String) {
        while (pos < end && !matches(pos, close)) pos++
        pos = minOf(pos + close.length, end)
    }

    /** Moves after a string between two [quote]s on one line. `\\` hides the next character, also a line break. */
    protected fun skipString(quote: Char) {
        pos++
        while (pos < end && ch() != quote && ch() != '\n') pos += if (ch() == '\\') 2 else 1
        if (ch() == quote) pos++
        pos = minOf(pos, end)
    }

    /** Whether there was something to skip. */
    @IgnorableReturnValue
    protected inline fun skipWhile(test: (Char) -> Boolean): Boolean {
        val from = pos
        while (pos < end && test(buf[pos])) pos++
        return pos > from
    }

    /** The state before the token at [pos]. The editor can lex again from a token in state 0. */
    protected open fun stateHere(): Int {
        return 0
    }

    /** What the current token has so far. */
    protected fun textSoFar(): String {
        return buf
            .subSequence(start, pos)
            .toString()
    }

    private fun skipDigits() {
        skipWhile { it.isDigit() || it == '_' }
    }
}
