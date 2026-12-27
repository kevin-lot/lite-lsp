package me.kevinlot.lite.proto.lexer

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.proto.lexer.PbTokens as T

/** Protocol Buffers lexer, after the language specification. Each token is complete, so the editor can restart at each one. */
class PbLexer : LiteLexer() {
    private companion object {
        fun isDigit(c: Char) = c in '0'..'9'

        fun isHexDigit(c: Char) = isDigit(c) || c.lowercaseChar() in 'a'..'f'

        fun isNamePart(c: Char) = isNameStart(c) || isDigit(c)

        fun isNameStart(c: Char) = c == '_' || c in 'a'..'z' || c in 'A'..'Z'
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
            matches(pos, "/*") -> blockComment()
            c == '"' || c == '\'' -> string(c)
            isDigit(c) || (c == '.' && isDigit(ch(1))) -> number()
            isNameStart(c) -> {
                skipWhile(::isNamePart)
                T.KEYWORDS[textSoFar()] ?: T.ID
            }
            else -> operator(T.OPERATORS)
        }
    }

    /** To the end of the file when it is not closed. */
    private fun blockComment(): IElementType {
        pos += 2
        while (pos < end && !matches(pos, "*/")) pos++
        pos = minOf(pos + 2, end)
        return T.BLOCK_COMMENT
    }

    /** `1`, `017`, `0xFF`, `1.5`, `.5`, `1e-3`. */
    private fun number(): IElementType {
        if (ch() == '0' && ch(1).lowercaseChar() == 'x') {
            pos += 2
            skipWhile(::isHexDigit)
            return T.NUMBER
        }
        skipWhile(::isDigit)
        if (ch() == '.') {
            pos++
            skipWhile(::isDigit)
        }
        val sign = if (ch(1) == '+' || ch(1) == '-') 1 else 0
        if (ch().lowercaseChar() == 'e' && isDigit(ch(1 + sign))) {
            pos += 1 + sign
            skipWhile(::isDigit)
        }
        return T.NUMBER
    }

    /** Stops at the end of the line when it is not closed. */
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
