package me.kevinlot.lite.dart

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.InterpolationTokens
import me.kevinlot.lite.core.LiteInterpolationLexer
import me.kevinlot.lite.core.StringDelimiter
import me.kevinlot.lite.dart.DartTokens as T

/**
 * Dart lexer, after the language specification. A soft keyword (`get`, `async`…) is a name: the parser knows its place.
 */
class DartLexer : LiteInterpolationLexer(
    InterpolationTokens(
        T.STRING_BEGIN,
        T.DOLLAR,
        T.STRING_END,
        T.STRING_TEXT,
    ),
) {
    private companion object {
        fun isNamePart(c: Char): Boolean {
            return c.isLetterOrDigit() || c == '_' || c == '$'
        }
    }

    override fun code(): IElementType? {
        val c = ch()
        return trivia() ?: when {
            c == '"' || c == '\'' -> {
                openString(delimiter(c))
                null
            }
            c == 'r' && (ch(1) == '"' || ch(1) == '\'') -> rawString()
            c.isDigit() || (c == '.' && ch(1).isDigit()) -> {
                number("x")
                T.NUMBER
            }
            isNamePart(c) -> {
                skipWhile(::isNamePart)
                T.KEYWORDS[textSoFar()] ?: T.IDENT
            }
            else -> punctuation()
        }
    }

    override fun interpolatedName(): IElementType {
        return if (textSoFar() == "this") T.kw("this") else T.IDENT
    }

    /** The string that starts with [quote] at the position: three of them make it multiline. */
    private fun delimiter(quote: Char): StringDelimiter {
        val isTriple = ch(1) == quote && ch(2) == quote
        return StringDelimiter(
            quote.toString().repeat(if (isTriple) 3 else 1),
            multiline = isTriple,
        )
    }

    private fun punctuation(): IElementType {
        val token = operator(T.OPERATORS)
        if (token == T.LBRACE) openBrace()
        if (token == T.RBRACE) closeBrace()
        return token
    }

    /** `r'…'` or `r"""…"""`: no escape and no code. */
    private fun rawString(): IElementType {
        pos++
        val delimiter = delimiter(ch())
        pos += delimiter.open.length
        while (pos < end && !matches(pos, delimiter.close) && (delimiter.multiline || ch() != '\n')) pos++
        if (matches(pos, delimiter.close)) pos += delimiter.close.length
        return T.RAW_STRING
    }

    /** White space and comments, or null at a token. */
    private fun trivia(): IElementType? {
        return when {
            skipWhile(Char::isWhitespace) -> T.WHITE_SPACE
            matches(pos, "//") || (pos == 0 && matches(pos, "#!")) -> {
                val isDoc = matches(pos, "///")
                skipLine()
                if (isDoc) T.DOC_COMMENT else T.LINE_COMMENT
            }
            matches(pos, "/*") -> {
                val isDoc = ch(2) == '*' && ch(3) != '/'
                skipNestedComment()
                if (isDoc) T.DOC_COMMENT else T.BLOCK_COMMENT
            }
            else -> null
        }
    }
}
