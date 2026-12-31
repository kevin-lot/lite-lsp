package me.kevinlot.lite.lua

import com.intellij.lang.ASTNode
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.ILeafElementType
import com.intellij.psi.tree.TokenSet

/** Builds its own leaves: the only way to give annotation lines a PSI class without an AST factory extension. */
class LuaDocCommentType(
    debugName: String,
) : IElementType(
    debugName,
    LuaLanguage,
), ILeafElementType {
    override fun createLeafNode(leafText: CharSequence): ASTNode {
        return LuaAnnotation.leaf(this, leafText)
    }
}

class LuaTokenType(
    debugName: String,
) : IElementType(
    debugName,
    LuaLanguage,
)

object LuaTokens {
    val COMMENT = LuaTokenType("COMMENT")

    /** One line that starts with `---`. */
    val DOC_COMMENT = LuaDocCommentType("DOC_COMMENT")

    val ID = LuaTokenType("ID")
    val NUMBER = LuaTokenType("NUMBER")
    val SHEBANG = LuaTokenType("SHEBANG")
    val STRING = LuaTokenType("STRING")
    val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE

    val KEYWORDS: Map<String, LuaTokenType> = listOf(
        "and",
        "break",
        "do",
        "else",
        "elseif",
        "end",
        "false",
        "for",
        "function",
        "goto",
        "if",
        "in",
        "local",
        "nil",
        "not",
        "or",
        "repeat",
        "return",
        "then",
        "true",
        "until",
        "while",
    )
        .associateWith { LuaTokenType(it.uppercase() + "_KEYWORD") }

    val OPERATORS: Map<String, LuaTokenType> = (
        "# % & ( ) * + , - . .. ... / // : :: ; < << <= = == > >= >> [ ] ^ { | } ~ ~="
    )
        .split(' ')
        .associateWith(::LuaTokenType)

    val ASSIGN = op("=")
    val COLON = op(":")
    val COMMA = op(",")
    val DOT = op(".")
    val DOUBLE_COLON = op("::")
    val ELLIPSIS = op("...")
    val LBRACK = op("[")
    val LCURLY = op("{")
    val LPAREN = op("(")
    val RBRACK = op("]")
    val RCURLY = op("}")
    val RPAREN = op(")")
    val SEMI = op(";")

    val COMMENTS = TokenSet.create(COMMENT, DOC_COMMENT, SHEBANG)
    val KEYWORD_SET: TokenSet = TokenSet.create(*KEYWORDS.values.toTypedArray())

    /** The operators that have a color: not the brackets, nor the punctuation. */
    val OPERATOR_SET: TokenSet = TokenSet.andNot(
        TokenSet.create(*OPERATORS.values.toTypedArray()),
        TokenSet.create(
            COLON,
            COMMA,
            DOT,
            DOUBLE_COLON,
            ELLIPSIS,
            LBRACK,
            LCURLY,
            LPAREN,
            RBRACK,
            RCURLY,
            RPAREN,
            SEMI,
        ),
    )

    val STRINGS = TokenSet.create(STRING)

    fun kw(word: String): LuaTokenType {
        return KEYWORDS.getValue(word)
    }

    fun op(text: String): LuaTokenType {
        return OPERATORS.getValue(text)
    }
}
