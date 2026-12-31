package me.kevinlot.lite.groovy

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.InterpolationTokens
import me.kevinlot.lite.core.LiteInterpolationLexer
import me.kevinlot.lite.core.StringDelimiter
import me.kevinlot.lite.groovy.GroovyTokens as T

/**
 * Groovy lexer, after the language documentation. `/` divides after a value, and opens a string at the other places.
 */
class GroovyLexer : LiteInterpolationLexer(
    InterpolationTokens(
        T.GSTRING_BEGIN,
        T.DOLLAR,
        T.GSTRING_END,
        T.GSTRING_TEXT,
    ),
) {
    private companion object {
        val LINE = StringDelimiter("\"", multiline = false)
        val BLOCK = StringDelimiter("\"\"\"")
        val SLASHY = StringDelimiter("/")
        val DOLLAR_SLASHY = StringDelimiter("$/", "/$")

        /** The keywords after which an expression starts. */
        val BEFORE_VALUE = TokenSet.create(
            T.kw("assert"),
            T.kw("case"),
            T.kw("do"),
            T.kw("else"),
            T.kw("in"),
            T.kw("return"),
            T.kw("throw"),
        )
        val VALUE_ENDS = TokenSet.orSet(
            TokenSet.andNot(T.KEYWORD_SET, BEFORE_VALUE),
            TokenSet.create(
                T.GSTRING_END,
                T.IDENT,
                T.NUMBER,
                T.RBRACE,
                T.RBRACK,
                T.RPAREN,
                T.STRING,
                T.op("++"),
                T.op("--"),
            ),
        )

        val NEGATED = listOf("in", "instanceof")

        fun isNamePart(c: Char): Boolean {
            return c.isLetterOrDigit() || c == '_' || c == '$'
        }

        fun isNameStart(c: Char): Boolean {
            return c.isLetter() || c == '_' || c == '$'
        }
    }

    /** The last token before the position on this line. A string counts from its start. */
    private var last: IElementType? = null

    /** A `/` that divides needs the token before it: the editor cannot start again there. */
    private val divides: Boolean
        get() {
            return last.let { it != null && it in VALUE_ENDS }
        }

    override fun code(): IElementType? {
        val token = trivia() ?: significant() ?: return null
        if (token != T.WHITE_SPACE && token != T.LINE_JOIN && token !in T.COMMENTS) last = token
        return token
    }

    /** `this` and the other keywords end the path: the `.class` of `$this.class` is text. */
    override fun interpolatedName(): IElementType {
        val isFirst = last != T.DOT
        val token = T.KEYWORDS[textSoFar()]?.takeIf { isFirst } ?: T.IDENT
        last = token
        return token
    }

    override fun pathLink(): IElementType? {
        val isLink = last == T.IDENT && ch() == '.' && isInterpolatedNameStart(ch(1))
        last = if (isLink) T.DOT else T.GSTRING_END
        if (!isLink) return null
        pos++
        return T.DOT
    }

    override fun reset(initialState: Int) {
        super.reset(initialState)
        last = null
    }

    override fun stateHere(): Int {
        return if (divides) 1 else super.stateHere()
    }

    override fun textStep(
        delimiter: StringDelimiter,
        i: Int,
    ): Int {
        val isEscape = when (delimiter) {
            DOLLAR_SLASHY -> matches(i, "$$") || matches(i, "$/")
            SLASHY -> matches(i, "\\/")
            else -> at(i) == '\\'
        }
        return if (isEscape) 2 else 1
    }

    /** `"…"` without code is one token. */
    private fun doubleQuoted(): IElementType? {
        val delimiter = if (matches(pos, BLOCK.open)) BLOCK else LINE
        var i = pos + delimiter.open.length
        while (i < end && !matches(i, delimiter.close)) {
            if (interpolates(i) || (!delimiter.multiline && at(i) == '\n')) return opened(delimiter)
            i += textStep(delimiter, i)
        }
        if (i >= end) return opened(delimiter)
        pos = i + delimiter.close.length
        return T.STRING
    }

    /** `!`, or `!in` and `!instanceof`: `!interval` is not one of them. */
    private fun negation(): IElementType {
        if (ch(1) == '=') return punctuation()
        val word = NEGATED
            .firstOrNull { matches(pos + 1, it) && !isNamePart(ch(1 + it.length)) }
            .orEmpty()
        pos += 1 + word.length
        return T.op("!$word")
    }

    private fun opened(delimiter: StringDelimiter): IElementType? {
        openString(delimiter)
        last = T.GSTRING_END
        return null
    }

    private fun punctuation(): IElementType {
        val token = operator(T.OPERATORS)
        if (token == T.LBRACE) openBrace()
        if (token == T.RBRACE) closeBrace()
        return token
    }

    private fun significant(): IElementType? {
        val c = ch()
        return when {
            c == '\'' -> {
                singleQuoted()
                T.STRING
            }
            c == '"' -> doubleQuoted()
            matches(pos, DOLLAR_SLASHY.open) && !divides -> opened(DOLLAR_SLASHY)
            c == '/' && !divides -> opened(SLASHY)
            c.isDigit() || (c == '.' && ch(1).isDigit()) -> {
                number("bx", "dDfFgGiIlL")
                T.NUMBER
            }
            isNameStart(c) -> word()
            c == '!' -> negation()
            else -> punctuation()
        }
    }

    private fun singleQuoted() {
        if (!matches(pos, "'''")) {
            skipString('\'')
            return
        }
        pos += 3
        while (pos < end && !matches(pos, "'''")) pos += if (ch() == '\\') 2 else 1
        pos = minOf(pos + 3, end)
    }

    /** White space and comments, or null at a token. */
    private fun trivia(): IElementType? {
        val from = pos
        if (skipWhile(Char::isWhitespace)) {
            // a slash after a line break opens a string
            if ((from until pos).any { at(it) == '\n' }) last = null
            return T.WHITE_SPACE
        }
        return when {
            matches(pos, "\\\n") || matches(pos, "\\\r\n") -> {
                skipLine()
                pos++
                T.LINE_JOIN
            }
            pos == 0 && matches(pos, "#!") -> {
                skipLine()
                T.SHEBANG
            }
            matches(pos, "//") -> {
                skipLine()
                T.LINE_COMMENT
            }
            matches(pos, "/*") -> {
                val isDoc = ch(2) == '*'
                pos += 2
                skipPast("*/")
                if (isDoc) T.DOC_COMMENT else T.BLOCK_COMMENT
            }
            else -> null
        }
    }

    private fun word(): IElementType {
        skipWhile(::isNamePart)
        val sealed = "-sealed"
        if (textSoFar() == "non" && matches(pos, sealed)) pos += sealed.length
        return T.KEYWORDS[textSoFar()] ?: T.IDENT
    }
}
