package me.kevinlot.lite.kotlin.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.InterpolationTokens
import me.kevinlot.lite.core.LiteInterpolationLexer
import me.kevinlot.lite.core.StringDelimiter
import me.kevinlot.lite.kotlin.lexer.KtTokens as T

/**
 * Kotlin lexer, after the language specification. A soft keyword (`data`, `get`…) is a name: the parser knows its
 * place.
 */
class KtLexer : LiteInterpolationLexer(
    InterpolationTokens(
        T.STRING_BEGIN,
        T.DOLLAR,
        T.STRING_END,
        T.STRING_TEXT,
        T.ESCAPE,
    ),
) {
    private companion object {
        const val TRIPLE = "\"\"\""
        const val UNICODE_ESCAPE = 6

        fun isNamePart(c: Char): Boolean {
            return c.isLetterOrDigit() || c == '_'
        }
    }

    /** A `"""` followed by more quotes is still text. */
    override fun closes(
        delimiter: StringDelimiter,
        i: Int,
    ): Boolean {
        return super.closes(delimiter, i) && (!delimiter.multiline || at(i + TRIPLE.length) != '"')
    }

    override fun code(): IElementType? {
        val c = ch()
        return trivia() ?: when {
            c == '"' || c == '$' -> string()
            c == '\'' -> {
                skipString('\'')
                T.CHARACTER
            }
            c == '`' -> escapedName()
            c.isDigit() || (c == '.' && ch(1).isDigit()) -> number()
            isInterpolatedNameStart(c) -> word()
            c == '!' -> negation()
            else -> punctuation()
        }
    }

    override fun interpolatedName(): IElementType {
        return if (textSoFar() == "this") T.kw("this") else T.IDENT
    }

    override fun interpolatedNameEnd(i: Int): Int {
        return if (at(i) == '`') escapedNameEnd(i) else super.interpolatedNameEnd(i)
    }

    override fun textStep(
        delimiter: StringDelimiter,
        i: Int,
    ): Int {
        if (delimiter.multiline || at(i) != '\\' || at(i + 1) == '\n') return 1
        val isUnicode = at(i + 1) == 'u' && (2 until UNICODE_ESCAPE).all { at(i + it).digitToIntOrNull(16) != null }
        return if (isUnicode) UNICODE_ESCAPE else 2
    }

    private fun escapedName(): IElementType {
        val close = escapedNameEnd(pos)
        if (close == pos) {
            pos++
            return TokenType.BAD_CHARACTER
        }
        pos = close
        return T.IDENT
    }

    /** After the name between backticks at [i], or [i] when it does not close on its line. */
    private fun escapedNameEnd(i: Int): Int {
        var close = i + 1
        while (close < end && at(close) != '`' && at(close) != '\n') close++
        return if (at(close) == '`' && close > i + 1) close + 1 else i
    }

    /** `!`, or `!in` and `!is`: `!island` is not one of them. */
    private fun negation(): IElementType {
        val word = "${ch(1)}${ch(2)}"
        if ((word != "in" && word != "is") || isNamePart(ch(3))) return punctuation()
        pos += 3
        return T.kw("!$word")
    }

    private fun number(): IElementType {
        number("bx", "fF")
        if (ch() in "uU") pos++
        if (ch() == 'L' || ch() == 'l') pos++
        val text = textSoFar().lowercase()
        val isFloat = !text.startsWith("0x") && !text.startsWith("0b") && text.any { it in ".ef" }
        return if (isFloat) T.FLOAT else T.INTEGER
    }

    private fun punctuation(): IElementType {
        val token = operator(T.OPERATORS)
        if (token == T.LBRACE) openBrace()
        if (token == T.RBRACE) closeBrace()
        return token
    }

    /** `"…"` or `"""…"""`, also after some `$`: `$$"…"` has its code after `$$`. */
    private fun string(): IElementType? {
        var quote = pos
        while (at(quote) == '$') quote++
        if (at(quote) != '"') {
            pos = quote
            return TokenType.BAD_CHARACTER
        }
        val dollars = quote - pos
        val isRaw = matches(quote, TRIPLE)
        val close = if (isRaw) TRIPLE else "\""
        openString(StringDelimiter(
            "$".repeat(dollars) + close,
            close,
            isRaw,
            maxOf(dollars, 1),
        ))
        return null
    }

    /** White space and comments, or null at a token. */
    private fun trivia(): IElementType? {
        return when {
            skipWhile(Char::isWhitespace) -> T.WHITE_SPACE
            pos == 0 && matches(pos, "#!") -> {
                skipLine()
                T.SHEBANG
            }
            matches(pos, "//") -> {
                skipLine()
                T.LINE_COMMENT
            }
            matches(pos, "/*") -> {
                val isDoc = ch(2) == '*' && ch(3) != '/'
                skipNestedComment()
                if (isDoc) T.DOC_COMMENT else T.BLOCK_COMMENT
            }
            else -> null
        }
    }

    private fun word(): IElementType {
        skipWhile(::isNamePart)
        if (textSoFar() == "as" && ch() == '?') pos++
        return T.KEYWORDS[textSoFar()] ?: T.IDENT
    }
}
