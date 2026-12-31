package me.kevinlot.lite.rust.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteLexer
import me.kevinlot.lite.rust.lexer.RsTokens as T

/** Rust lexer, after the Rust reference. A soft keyword (`async`, `union`…) is a name: the parser knows its place. */
class RsLexer : LiteLexer() {
    private companion object {
        /** The state after a dot: `0.1` in `a.0.1` is two fields, not a number. */
        const val AFTER_DOT = 1

        val EXPONENT = Regex("[0-9_]+[eE][-+0-9_].*")
        val RADIX = Regex("0[box].*")

        fun isNamePart(c: Char): Boolean {
            return c.isLetterOrDigit() || c == '_'
        }

        fun isNameStart(c: Char): Boolean {
            return c.isLetter() || c == '_'
        }
    }

    private var isAfterDot = false

    override fun next(): IElementType {
        val token = token()
        if (token != TokenType.WHITE_SPACE && token !in T.COMMENTS) isAfterDot = token == T.DOT
        return token
    }

    override fun reset(initialState: Int) {
        isAfterDot = initialState == AFTER_DOT
    }

    override fun stateHere(): Int {
        return if (isAfterDot) AFTER_DOT else 0
    }

    /** `#! [a]` is an attribute. */
    private fun atShebang(): Boolean {
        if (pos != 0 || !matches(0, "#!")) return false
        val next = (2 until end).firstOrNull { !at(it).isWhitespace() } ?: end
        return at(next) != '['
    }

    private fun blockComment(): IElementType {
        val isInner = matches(pos, "/*!")
        val isOuter = matches(pos, "/**") && ch(3) != '*' && ch(3) != '/'
        skipNestedComment()
        return if (isInner || isOuter) T.DOC_COMMENT else T.BLOCK_COMMENT
    }

    /** `'a'` with the token [character], or the lifetime `'a`. */
    private fun character(character: IElementType): IElementType {
        val length = if (ch(1).isHighSurrogate()) 2 else 1
        when {
            ch(1) == '\\' -> skipString('\'')
            ch(1) != '\n' && ch(length + 1) == '\'' -> pos += length + 2
            isNameStart(ch(1)) -> {
                pos += if (matches(pos, "'r#")) 3 else 1
                skipWhile(::isNamePart)
                return T.LIFETIME
            }
            else -> {
                pos++
                return TokenType.BAD_CHARACTER
            }
        }
        return character
    }

    private fun lineComment(): IElementType {
        val isDoc = matches(pos, "//!") || (matches(pos, "///") && ch(3) != '/')
        skipLine()
        return if (isDoc) T.DOC_COMMENT else T.LINE_COMMENT
    }

    private fun name(): IElementType {
        if (matches(pos, "r#") && isNameStart(ch(2))) {
            pos += 2
            skipWhile(::isNamePart)
            return T.IDENT
        }
        skipWhile(::isNamePart)
        return when (val text = textSoFar()) {
            "_" -> T.UNDERSCORE
            "false",
            "true" -> T.BOOLEAN
            else -> T.KEYWORDS[text] ?: T.IDENT
        }
    }

    private fun numeral(): IElementType {
        if (isAfterDot) {
            skipWhile(Char::isDigit)
            return T.INTEGER
        }
        // `1.` is a number, but not in `1..2` nor in `1.max(2)`
        val dot = (pos until bufferEnd).firstOrNull { !at(it).isDigit() && at(it) != '_' } ?: bufferEnd
        number(
            "box",
            endsWithDot = at(dot) == '.' && at(dot + 1) != '.' && !isNameStart(at(dot + 1)),
        )
        skipWhile(::isNamePart)
        val text = textSoFar()
        val isFloat = !RADIX.matches(text) && ('.' in text || 'f' in text || EXPONENT.matches(text))
        return if (isFloat) T.FLOAT else T.INTEGER
    }

    /** The string that starts here, after its prefix: `r#"…"#`, `b"…"`, `br"…"`, `c"…"`. Null when there is none. */
    private fun prefixed(): IElementType? {
        if (ch() !in "bcr") return null
        if (matches(pos, "b'")) {
            pos++
            return character(T.BYTE)
        }
        val isBytes = ch() != 'r'
        var quote = if (isBytes) 1 else 0
        val isRaw = ch(quote) == 'r'
        if (isRaw) quote++
        val prefix = quote
        while (isRaw && ch(quote) == '#') quote++
        if (ch(quote) != '"') return null
        pos += quote
        if (isRaw) {
            pos++
            skipPast("\"" + "#".repeat(quote - prefix))
        }
        if (!isRaw) string()
        return if (isBytes) T.BYTE_STRING else T.STRING
    }

    /** Moves after the string at the position, which can have many lines. */
    private fun string() {
        pos++
        while (pos < bufferEnd && ch() != '"') pos += if (ch() == '\\') 2 else 1
        pos = minOf(pos + 1, bufferEnd)
    }

    private fun token(): IElementType {
        val c = ch()
        return when {
            c.isWhitespace() -> {
                skipWhile(Char::isWhitespace)
                TokenType.WHITE_SPACE
            }
            matches(pos, "//") -> lineComment()
            matches(pos, "/*") -> blockComment()
            atShebang() -> lineComment()
            c == '"' -> {
                string()
                T.STRING
            }
            c == '\'' -> character(T.CHARACTER)
            c.isDigit() -> numeral()
            isNameStart(c) -> prefixed() ?: name()
            else -> operator(T.OPERATORS)
        }
    }
}
