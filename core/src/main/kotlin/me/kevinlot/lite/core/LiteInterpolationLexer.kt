package me.kevinlot.lite.core

import com.intellij.psi.tree.IElementType

/**
 * A lexer of a language whose strings have `$name` and `${code}`, with other strings in the code. A language only writes [code].
 * State: 0 = code outside any string, 1 = inside a string.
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

    override fun reset(initialState: Int) = frames.clear()

    override fun stateHere(): Int = minOf(frames.size, 1)

    /** The code has a `}`: the one that closes `${` goes back to the text. */
    protected fun closeBrace() {
        val code = frames.lastOrNull() as? Frame.Code ?: return
        if (--code.depth <= 0) pop()
    }

    protected open fun closes(
        delimiter: StringDelimiter,
        i: Int,
    ): Boolean = matches(i, delimiter.close)

    protected fun interpolates(i: Int): Boolean = at(i) == '$' && (at(i + 1) == '{' || isInterpolatedNameStart(at(i + 1)))

    protected fun isInterpolatedNameStart(c: Char): Boolean = c.isLetter() || c == '_'

    protected fun openBrace() {
        val code = frames.lastOrNull() as? Frame.Code ?: return
        code.depth++
    }

    /** The next tokens are those of the string that starts at the position. */
    protected fun openString(delimiter: StringDelimiter) {
        frames += Frame.Text(delimiter)
    }

    /** Reads the link between two names of `$a.b`. By default, `$` takes one name. */
    protected open fun pathLink(): IElementType? = null

    /** The length of the piece of text at [i]: an escape is one piece. */
    protected open fun textStep(
        delimiter: StringDelimiter,
        i: Int,
    ): Int = if (at(i) == '\\') 2 else 1

    private fun name(frame: Frame.Name): IElementType? {
        if (frame.isRead) {
            val link = pathLink()
            if (link == null) pop()
            frame.isRead = false
            return link
        }
        skipWhile { it.isLetterOrDigit() || it == '_' }
        frame.isRead = true
        return interpolatedName()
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
        if (interpolates(pos)) {
            pos++
            frames += if (ch() == '{') Frame.Code() else Frame.Name()
            return tokens.dollar
        }
        val from = pos
        while (pos < end && !textEnds(delimiter)) pos += textStep(delimiter, pos)
        pos = minOf(pos, end)
        if (pos > from) return tokens.text
        pop()
        return null
    }

    private fun textEnds(delimiter: StringDelimiter): Boolean {
        return closes(delimiter, pos) || interpolates(pos) || (!delimiter.multiline && ch() == '\n')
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

/** The tokens of a string that has code: `"a $b ${c}"`. */
data class InterpolationTokens(
    val begin: IElementType,
    val dollar: IElementType,
    val end: IElementType,
    val text: IElementType,
)

/** How a string starts and ends. Without [multiline], it also ends with its line. */
data class StringDelimiter(
    val open: String,
    val close: String = open,
    val multiline: Boolean = true,
)
