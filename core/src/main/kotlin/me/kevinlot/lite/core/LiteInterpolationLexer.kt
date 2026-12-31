package me.kevinlot.lite.core

import com.intellij.psi.tree.IElementType

/**
 * A lexer of a language whose strings have `$name` and `${code}`, with other strings in the code. A language only
 * writes [code]. State: 0 = code outside any string, 1 = inside a string.
 */
abstract class LiteInterpolationLexer(
    private val tokens: InterpolationTokens,
) : LiteLexer() {
    private val frames = ArrayList<Frame>()

    /** Reads a token of code, or gives null after [openString]. */
    protected abstract fun code(): IElementType?

    /** The token of the name that follows `$`: it is read. */
    protected abstract fun interpolatedName(): IElementType

    final override fun next(): IElementType {
        while (true) {
            val token = when (val frame = frames.lastOrNull()) {
                is Frame.Name -> name(frame)
                is Frame.Text -> text(frame)
                else -> code()
            }
            if (token != null) return token
        }
    }

    override fun reset(initialState: Int) {
        frames.clear()
    }

    override fun stateHere(): Int {
        return minOf(frames.size, 1)
    }

    /** The code has a `}`: the one that closes `${` goes back to the text. */
    protected fun closeBrace() {
        val code = frames.lastOrNull() as? Frame.Code ?: return
        if (--code.depth <= 0) pop()
    }

    protected open fun closes(
        delimiter: StringDelimiter,
        i: Int,
    ): Boolean {
        return matches(i, delimiter.close)
    }

    /** The end of the name that starts at [i], or [i] without a name. */
    protected open fun interpolatedNameEnd(i: Int): Int {
        if (!isInterpolatedNameStart(at(i))) return i
        var last = i
        while (at(last).let { it.isLetterOrDigit() || it == '_' }) last++
        return last
    }

    /** At the [dollars] and then a name or `{`. */
    protected fun interpolates(
        i: Int,
        dollars: Int = 1,
    ): Boolean {
        if (at(i) != '$') return false
        val code = i + dollars
        // from the end, so that a long run of `$` is not read again for each of its characters
        val hasDollars = (code - 1 downTo i).all { at(it) == '$' }
        return hasDollars && (at(code) == '{' || interpolatedNameEnd(code) > code)
    }

    protected fun isInterpolatedNameStart(c: Char): Boolean {
        return c.isLetter() || c == '_'
    }

    protected fun openBrace() {
        val code = frames.lastOrNull() as? Frame.Code ?: return
        code.depth++
    }

    /** The next tokens are those of the string that starts at the position. */
    protected fun openString(delimiter: StringDelimiter) {
        frames += Frame.Text(delimiter)
    }

    /** Reads the link between two names of `$a.b`. By default, `$` takes one name. */
    protected open fun pathLink(): IElementType? {
        return null
    }

    /** The length of the piece of text at [i]: an escape is one piece. */
    protected open fun textStep(
        delimiter: StringDelimiter,
        i: Int,
    ): Int {
        return if (at(i) == '\\') 2 else 1
    }

    private fun name(frame: Frame.Name): IElementType? {
        if (frame.isRead) {
            val link = pathLink()
            if (link == null) pop()
            frame.isRead = false
            return link
        }
        pos = interpolatedNameEnd(pos)
        frame.isRead = true
        return interpolatedName()
    }

    /** Some text, or one escape when it has its own token. Null at the end of a line that ends the string. */
    private fun piece(delimiter: StringDelimiter): IElementType? {
        val from = pos
        while (pos < end && !textEnds(delimiter)) {
            val step = textStep(delimiter, pos)
            val isEscape = tokens.escape != null && step > 1
            if (isEscape && pos > from) break
            pos = minOf(pos + step, end)
            if (isEscape) return tokens.escape
        }
        if (pos > from) return tokens.text
        pop()
        return null
    }

    private fun pop() {
        frames.removeAt(frames.size - 1)
    }

    private fun text(frame: Frame.Text): IElementType? {
        val delimiter = frame.delimiter
        if (!frame.isOpen) {
            frame.isOpen = true
            pos += delimiter.open.length
            return tokens.begin
        }
        if (closes(delimiter, pos)) {
            pos += delimiter.close.length
            pop()
            return tokens.end
        }
        if (interpolates(pos, delimiter.dollars)) {
            pos += delimiter.dollars
            frames += if (ch() == '{') Frame.Code() else Frame.Name()
            return tokens.dollar
        }
        return piece(delimiter)
    }

    private fun textEnds(delimiter: StringDelimiter): Boolean {
        return closes(delimiter, pos) || interpolates(pos, delimiter.dollars) || (!delimiter.multiline && ch() == '\n')
    }

    private sealed class Frame {
        /** `{ … }` after `$`, with its number of open braces. */
        class Code(
            var depth: Int = 0,
        ) : Frame()

        class Name(
            var isRead: Boolean = false,
        ) : Frame()

        class Text(
            val delimiter: StringDelimiter,
            var isOpen: Boolean = false,
        ) : Frame()
    }
}

/** The tokens of a string that has code: `"a $b ${c}"`. Without [escape], an escape is a part of the text. */
data class InterpolationTokens(
    val begin: IElementType,
    val dollar: IElementType,
    val end: IElementType,
    val text: IElementType,
    val escape: IElementType? = null,
)

/**
 * How a string starts and ends. Without [multiline], it also ends with its line. Its code comes after [dollars] `$`.
 */
data class StringDelimiter(
    val open: String,
    val close: String = open,
    val multiline: Boolean = true,
    val dollars: Int = 1,
)
