package me.kevinlot.lite.proto.lexer

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.proto.lexer.PbTokens as T

/**
 * Protocol Buffers lexer, after the language specification. Each token is complete, so the editor can restart at each
 * one.
 */
class PbLexer : LiteLexer() {
    private companion object {
        fun isDigit(c: Char): Boolean {
            return c in '0'..'9'
        }

        fun isNamePart(c: Char): Boolean {
            return isNameStart(c) || isDigit(c)
        }

        fun isNameStart(c: Char): Boolean {
            return c == '_' || c in 'a'..'z' || c in 'A'..'Z'
        }
    }

    override fun next(): IElementType {
        val c = ch()
        return when {
            c.isWhitespace() -> {
                skipWhile(Char::isWhitespace)
                T.WHITE_SPACE
            }
            matches(pos, "//") -> {
                skipLine()
                T.LINE_COMMENT
            }
            matches(pos, "/*") -> {
                pos += 2
                skipPast("*/")
                T.BLOCK_COMMENT
            }
            c == '"' || c == '\'' -> string(c)
            isDigit(c) || (c == '.' && isDigit(ch(1))) -> {
                number("x", endsWithDot = true)
                T.NUMBER
            }
            isNameStart(c) -> {
                skipWhile(::isNamePart)
                T.KEYWORDS[textSoFar()] ?: T.ID
            }
            else -> operator(T.OPERATORS)
        }
    }

    /** Stops at the end of the line when it is not closed, also after a `\`. */
    private fun string(quote: Char): IElementType {
        pos++
        while (pos < end && ch() != '\n') {
            val c = ch()
            pos++
            if (c == quote) break
            if (c == '\\' && pos < end && ch() != '\n') pos++
        }
        return T.STRING
    }
}
