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

    final override fun getBufferEnd() = end

    final override fun getBufferSequence() = buf

    final override fun getState() = state

    final override fun getTokenEnd() = pos

    final override fun getTokenStart() = start

    final override fun getTokenType() = type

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
    protected fun at(i: Int): Char = if (i < end) buf[i] else '\u0000'

    /** The character [i] after the position, or `\u0000` after the end. */
    protected fun ch(i: Int = 0): Char = at(pos + i)

    protected fun matches(
        i: Int,
        text: String,
    ): Boolean = i + text.length <= end && buf.startsWith(text, i)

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
    protected open fun reset(initialState: Int) = Unit

    protected fun skipLine() {
        skipWhile { it != '\n' }
    }

    /** Whether there was something to skip. */
    @IgnorableReturnValue
    protected inline fun skipWhile(test: (Char) -> Boolean): Boolean {
        val from = pos
        while (pos < end && test(buf[pos])) pos++
        return pos > from
    }

    /** The state before the token at [pos]. The editor can lex again from a token in state 0. */
    protected open fun stateHere(): Int = 0

    /** What the current token has so far. */
    protected fun textSoFar(): String = buf.subSequence(start, pos).toString()
}
