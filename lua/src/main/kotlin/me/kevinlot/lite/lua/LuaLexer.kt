package me.kevinlot.lite.lua

import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.lua.LuaTokens as T

/** Lua lexer, after the reference manual. Each token is complete, so the editor can restart at each one. */
class LuaLexer : LiteLexer() {
    private companion object {
        const val LONGEST_OPERATOR = 3

        /** The integers and the imaginary numbers of LuaJIT: `1ULL`, `2i`. */
        const val NUMBER_SUFFIXES = "iILlUu"

        fun isDigit(c: Char) = c in '0'..'9'

        fun isHexDigit(c: Char) = isDigit(c) || c.lowercaseChar() in 'a'..'f'

        fun isNamePart(c: Char) = isNameStart(c) || isDigit(c)

        /** LuaJIT accepts all that is not ASCII. */
        fun isNameStart(c: Char) = c == '_' || c in 'a'..'z' || c in 'A'..'Z' || (c.code > 127 && !c.isWhitespace())
    }

    override fun next(): IElementType {
        val c = ch()
        return when {
            c.isWhitespace() -> {
                skipWhile(Char::isWhitespace)
                T.WHITE_SPACE
            }
            pos == 0 && matches(pos, "#!") -> {
                skipLine()
                T.SHEBANG
            }
            matches(pos, "--") -> comment()
            c == '"' || c == '\'' -> string(c)
            c == '[' && longBracket() -> T.STRING
            isDigit(c) || (c == '.' && isDigit(ch(1))) -> number()
            isNameStart(c) -> {
                skipWhile(::isNamePart)
                T.KEYWORDS[textSoFar()] ?: T.ID
            }
            else -> operator()
        }
    }

    private fun comment(): IElementType {
        pos += 2
        if (longBracket()) return T.COMMENT
        val isDoc = ch() == '-'
        skipLine()
        return if (isDoc) T.DOC_COMMENT else T.COMMENT
    }

    /** Reads `[[…]]` or `[==[…]==]`, to the end of the file when it is not closed. */
    private fun longBracket(): Boolean {
        if (ch() != '[') return false
        var level = 0
        while (ch(level + 1) == '=') level++
        if (ch(level + 1) != '[') return false
        pos += level + 2
        val close = "]" + "=".repeat(level) + "]"
        while (pos < end && !matches(pos, close)) pos++
        pos = minOf(pos + close.length, end)
        return true
    }

    /** `1`, `1.5`, `.5`, `1e-3`, `0xFF`, `0x1p4`. The dots of `1..2` are an operator. */
    private fun number(): IElementType {
        val isHex = ch() == '0' && ch(1).lowercaseChar() == 'x'
        if (isHex) pos += 2
        val digit = if (isHex) ::isHexDigit else ::isDigit
        skipWhile(digit)
        if (ch() == '.' && ch(1) != '.') {
            pos++
            skipWhile(digit)
        }
        if (ch().lowercaseChar() == (if (isHex) 'p' else 'e')) {
            val sign = if (ch(1) == '+' || ch(1) == '-') 1 else 0
            if (isDigit(ch(1 + sign))) {
                pos += 1 + sign
                skipWhile(::isDigit)
            }
        }
        skipWhile { it in NUMBER_SUFFIXES }
        return T.NUMBER
    }

    private fun operator(): IElementType {
        val operator = T.operatorAt(buf.subSequence(pos, minOf(pos + LONGEST_OPERATOR, end)))
        pos += operator.length
        return operator.token
    }

    private fun skipSpaces() {
        pos++
        skipWhile(Char::isWhitespace)
    }

    /** Stops at the end of the line when it is not closed. `\` before a line break and `\z` go on. */
    private fun string(quote: Char): IElementType {
        pos++
        while (pos < end) {
            val c = ch()
            if (c == '\n') break
            pos++
            if (c == quote) break
            if (c != '\\') continue
            if (ch() == 'z') {
                skipSpaces()
                continue
            }
            pos = minOf(pos + 1, end)
        }
        return T.STRING
    }
}
