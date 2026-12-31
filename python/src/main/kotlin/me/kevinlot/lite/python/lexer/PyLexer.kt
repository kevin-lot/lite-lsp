package me.kevinlot.lite.python.lexer

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.python.lexer.PyTokens as T

/**
 * Python lexer, after the language reference. The parser reads the indentation: there is no token for it. State: 0 = a
 * restart point, 1 = in an f-string, 2 = in the header of a `def` or `class`, 3 = where a docstring can start.
 */
class PyLexer : LiteLexer() {
    private companion object {
        const val BEFORE_DOCSTRING = 3
        const val IN_FSTRING = 1
        const val IN_HEADER = 2
        const val LONGEST_PREFIX = 7
        const val NUMBER_SUFFIXES = "jJlLuU"
        const val PLAIN = 0

        val FSTRING_PREFIX = Regex(
            "[bcru]{0,3}[ft][bcru]{0,3}",
            RegexOption.IGNORE_CASE,
        )
        val STRING_PREFIX = Regex("[bcru]{0,3}", RegexOption.IGNORE_CASE)

        fun isNamePart(c: Char): Boolean {
            return isNameStart(c) || c.isDigit() || (c.code > 127 && Character.isUnicodeIdentifierPart(c))
        }

        fun isNameStart(c: Char): Boolean {
            return c == '_' || c.isLetter() || c.isSurrogate()
        }

        fun isQuote(c: Char): Boolean {
            return c == '"' || c == '\''
        }
    }

    private val frames = ArrayList<Frame>()
    private var place = PLAIN
    private var headerBrackets = 0

    override fun next(): IElementType {
        val frame = frames.lastOrNull()
        val token = frame
            ?.takeIf { it.mode != Mode.CODE }
            ?.let(::text)
            ?: code()
        if (token !in T.TRIVIA) place = placeAfter(token)
        return token
    }

    override fun reset(initialState: Int) {
        frames.clear()
        headerBrackets = 0
        place = if (pos == 0) BEFORE_DOCSTRING else PLAIN
    }

    override fun stateHere(): Int {
        if (frames.isNotEmpty()) return IN_FSTRING
        // the start of a file is a restart point: reset() knows it from its position
        return if (pos == 0) PLAIN else place
    }

    private fun code(): IElementType {
        val c = ch()
        return when {
            c.isWhitespace() -> {
                skipWhile(Char::isWhitespace)
                T.WHITE_SPACE
            }
            c == '#' -> {
                skipLine()
                T.COMMENT
            }
            c == '\\' -> lineJoin()
            isQuote(c) -> string()
            c.isDigit() || (c == '.' && ch(1).isDigit()) -> number()
            isNameStart(c) -> word()
            else -> operator(c)
        }
    }

    /** `1`, `1.5`, `.5`, `1e-3` */
    private fun decimal() {
        digits()
        if (ch() == '.') {
            pos++
            digits()
        }
        val exponent = if (ch(1) == '+' || ch(1) == '-') 2 else 1
        if (ch().lowercaseChar() == 'e' && ch(exponent).isDigit()) {
            pos += exponent
            digits()
        }
    }

    private fun digits(isDigit: (Char) -> Boolean = Char::isDigit) {
        while (isDigit(ch()) || (ch() == '_' && isDigit(ch(1)))) pos++
    }

    /** Leaves the innermost f-string, with the code that is open in it. */
    private fun dropString() {
        while (frames.removeLast().mode != Mode.TEXT) {}
    }

    private fun isEscapedBrace(frame: Frame): Boolean {
        return frame.mode == Mode.TEXT && ch(1) == '{'
    }

    private fun lineJoin(): IElementType {
        pos++
        val from = pos
        skipWhile { it == ' ' || it == '\t' }
        if (ch() == '\n') {
            pos++
            return T.LINE_JOIN
        }
        pos = from
        return T.BAD_CHARACTER
    }

    private fun number(): IElementType {
        val radix = ch(1).lowercaseChar()
        val isDigit = { c: Char -> c.isDigit() || (radix == 'x' && c.lowercaseChar() in 'a'..'f') }
        when {
            // `0or a` is a number and a keyword
            ch() == '0' && radix in "box" && isDigit(if (ch(2) == '_') ch(3) else ch(2)) -> {
                pos += 2
                digits(isDigit)
            }
            else -> decimal()
        }
        skipWhile { it in NUMBER_SUFFIXES }
        return T.NUMBER
    }

    /** In the code of an f-string, `}` ends the code, and `:` or `!` starts its format, unless a bracket is open. */
    private fun operator(c: Char): IElementType {
        val frame = frames.lastOrNull()
        if (frame != null && frame.brackets == 0) {
            if (c == '}') {
                pos++
                frames.removeLast()
                return T.FSTRING_RBRACE
            }
            if (c == ':') {
                pos++
                frame.mode = Mode.FORMAT
                return T.FSTRING_FORMAT
            }
        }
        if (frame != null && c == '!' && ch(1) != '=') {
            pos++
            skipWhile(::isNamePart)
            return T.FSTRING_CONVERSION
        }
        val token = operator(T.OPERATORS)
        if (token in T.OPENERS) frame?.let { it.brackets++ }
        if (token in T.CLOSERS) frame?.let { it.brackets = maxOf(0, it.brackets - 1) }
        return token
    }

    private fun placeAfter(token: IElementType): Int {
        if (token == T.kw("def") || token == T.kw("class")) {
            headerBrackets = 0
            return IN_HEADER
        }
        if (place != IN_HEADER) return PLAIN
        if (token in T.OPENERS) headerBrackets++
        if (token in T.CLOSERS) headerBrackets--
        if (token != T.COLON || headerBrackets > 0) return IN_HEADER
        return if (restOfLineIn("\n#")) BEFORE_DOCSTRING else PLAIN
    }

    /** Whether only blanks stand before the end of the file or one of the characters [stops]. */
    private fun restOfLineIn(stops: String): Boolean {
        val next = (pos until end).firstOrNull { buf[it] != ' ' && buf[it] != '\t' } ?: return true
        return buf[next] in stops
    }

    private fun string(): IElementType {
        val quotes = takeQuotes()
        while (pos < end) {
            val c = ch()
            when {
                c == '\\' -> pos = minOf(pos + 2, end)
                matches(pos, quotes) -> {
                    pos += quotes.length
                    break
                }
                c == '\n' && quotes.length == 1 -> break
                else -> pos++
            }
        }
        if (place == BEFORE_DOCSTRING && restOfLineIn("\n#;")) return T.DOCSTRING
        return T.STRING
    }

    private fun takeQuotes(): String {
        val quote = ch().toString()
        val quotes = quote
            .repeat(3)
            .takeIf { matches(pos, it) }
            ?: quote
        pos += quotes.length
        return quotes
    }

    /** The text of an f-string or of a format, or null at the end of a line that leaves the string open. */
    private fun text(frame: Frame): IElementType? {
        val quotes = frames
            .last { it.mode == Mode.TEXT }
            .quotes
        if (matches(pos, quotes)) {
            pos += quotes.length
            dropString()
            return T.FSTRING_END
        }
        if (ch() == '\n' && quotes.length == 1) {
            frames.clear()
            return null
        }
        if (ch() == '}' && frame.mode == Mode.FORMAT) {
            pos++
            frames.removeLast()
            return T.FSTRING_RBRACE
        }
        if (ch() == '{' && !isEscapedBrace(frame)) {
            pos++
            frames += Frame(Mode.CODE)
            return T.FSTRING_LBRACE
        }
        while (pos < end && !textEnds(frame, quotes)) pos = minOf(pos + textLength(frame), end)
        return T.FSTRING_TEXT
    }

    private fun textEnds(
        frame: Frame,
        quotes: String,
    ): Boolean {
        return when (ch()) {
            '\n' -> quotes.length == 1
            '{' -> !isEscapedBrace(frame)
            '}' -> frame.mode == Mode.FORMAT
            else -> matches(pos, quotes)
        }
    }

    /** `{{`, an escape such as `\"`, `\N{BULLET}`, or one character. */
    private fun textLength(frame: Frame): Int {
        if (ch() == '{') return 2
        if (ch() != '\\' || ch(1) == '{' || ch(1) == '}') return 1
        if (ch(1) != 'N' || ch(2) != '{' || frame.raw) return 2
        val close = (pos + 3 until end).firstOrNull { !buf[it].isLetterOrDigit() && buf[it] !in " -_" }
            ?: return end - pos
        return close - pos + (if (buf[close] == '}') 1 else 0)
    }

    private fun word(): IElementType {
        skipWhile(::isNamePart)
        val length = pos - start
        if (length <= LONGEST_PREFIX && isQuote(ch())) {
            val prefix = textSoFar()
            if (STRING_PREFIX.matches(prefix)) return string()
            if (FSTRING_PREFIX.matches(prefix)) {
                val raw = prefix.contains('r', ignoreCase = true)
                frames += Frame(Mode.TEXT, takeQuotes(), raw)
                return T.FSTRING_BEGIN
            }
        }
        val keyword = T.KEYWORDS[textSoFar()] ?: return T.IDENTIFIER
        // the f-string is not closed: this keyword starts a statement after it
        if (keyword in T.STATEMENT_KEYWORDS) frames.clear()
        return keyword
    }

    private enum class Mode {
        CODE,
        FORMAT,
        TEXT,
    }

    /**
     * An open f-string ([Mode.TEXT], with its [quotes]), or the code of a `{ }` in it, whose [mode] ends as
     * [Mode.FORMAT].
     */
    private class Frame(
        var mode: Mode,
        val quotes: String = "",
        val raw: Boolean = false,
        var brackets: Int = 0,
    )
}
