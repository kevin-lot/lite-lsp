// Token sets derived from intellij-rust (MIT, see THIRD_PARTY_LICENSE-intellij-rust.txt).
package me.kevinlot.lite.rust.psi

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.rust.RsLanguage
import me.kevinlot.lite.rust.parser.RustParserDefinition.Companion.BLOCK_COMMENT
import me.kevinlot.lite.rust.parser.RustParserDefinition.Companion.EOL_COMMENT
import me.kevinlot.lite.rust.parser.RustParserDefinition.Companion.INNER_BLOCK_DOC_COMMENT
import me.kevinlot.lite.rust.parser.RustParserDefinition.Companion.INNER_EOL_DOC_COMMENT
import me.kevinlot.lite.rust.parser.RustParserDefinition.Companion.OUTER_BLOCK_DOC_COMMENT
import me.kevinlot.lite.rust.parser.RustParserDefinition.Companion.OUTER_EOL_DOC_COMMENT
import me.kevinlot.lite.rust.psi.RsElementTypes as T

val RS_KEYWORDS = tokenSetOf(
    T.AS,
    T.ASYNC,
    T.AUTO,
    T.BOX,
    T.BREAK,
    T.CONST,
    T.CONTINUE,
    T.CRATE,
    T.CSELF,
    T.DEFAULT,
    T.DYN,
    T.ELSE,
    T.ENUM,
    T.EXTERN,
    T.FN,
    T.FOR,
    T.IF,
    T.IMPL,
    T.IN,
    T.MACRO_KW,
    T.LET,
    T.LOOP,
    T.MATCH,
    T.MOD,
    T.MOVE,
    T.MUT,
    T.PUB,
    T.RAW,
    T.REF,
    T.RETURN,
    T.SELF,
    T.STATIC,
    T.STRUCT,
    T.SUPER,
    T.TRAIT,
    T.TYPE_KW,
    T.UNION,
    T.UNSAFE,
    T.USE,
    T.WHERE,
    T.WHILE,
    T.YIELD,
)

val RS_OPERATORS = tokenSetOf(
    T.AND,
    T.ANDEQ,
    T.ARROW,
    T.FAT_ARROW,
    T.SHA,
    T.COLON,
    T.COLONCOLON,
    T.COMMA,
    T.DIV,
    T.DIVEQ,
    T.DOT,
    T.DOTDOT,
    T.DOTDOTDOT,
    T.DOTDOTEQ,
    T.EQ,
    T.EQEQ,
    T.EXCL,
    T.EXCLEQ,
    T.GT,
    T.LT,
    T.MINUS,
    T.MINUSEQ,
    T.MUL,
    T.MULEQ,
    T.OR,
    T.OREQ,
    T.PLUS,
    T.PLUSEQ,
    T.REM,
    T.REMEQ,
    T.SEMICOLON,
    T.XOR,
    T.XOREQ,
    T.Q,
    T.AT,
    T.DOLLAR,
    T.GTGTEQ,
    T.GTGT,
    T.GTEQ,
    T.LTLTEQ,
    T.LTLT,
    T.LTEQ,
    T.OROR,
    T.ANDAND,
)

val RS_DOC_COMMENTS = tokenSetOf(INNER_BLOCK_DOC_COMMENT, INNER_EOL_DOC_COMMENT, OUTER_BLOCK_DOC_COMMENT, OUTER_EOL_DOC_COMMENT)

val RS_REGULAR_COMMENTS = tokenSetOf(BLOCK_COMMENT, EOL_COMMENT)

val RS_COMMENTS: TokenSet = TokenSet.orSet(RS_REGULAR_COMMENTS, RS_DOC_COMMENTS)

val RS_ALL_STRING_LITERALS = tokenSetOf(
    T.STRING_LITERAL,
    T.BYTE_STRING_LITERAL,
    T.CSTRING_LITERAL,
    T.RAW_STRING_LITERAL,
    T.RAW_BYTE_STRING_LITERAL,
    T.RAW_CSTRING_LITERAL,
)
val RS_BLOCK_LIKE_EXPRESSIONS = tokenSetOf(T.WHILE_EXPR, T.IF_EXPR, T.FOR_EXPR, T.LOOP_EXPR, T.MATCH_EXPR, T.BLOCK_EXPR)

fun tokenSetOf(vararg tokens: IElementType): TokenSet = TokenSet.create(*tokens)

open class RsTokenType(
    debugName: String,
) : IElementType(debugName, RsLanguage)

/** Brace kinds of token trees. */
enum class MacroBraces(
    val openText: String,
    val closeText: String,
    val openToken: IElementType,
    val closeToken: IElementType,
) {
    PARENS("(", ")", T.LPAREN, T.RPAREN),
    BRACKS("[", "]", T.LBRACK, T.RBRACK),
    BRACES("{", "}", T.LBRACE, T.RBRACE),
    ;

    companion object {
        fun fromOpenToken(token: IElementType): MacroBraces? = when (token) {
            T.LPAREN -> PARENS
            T.LBRACK -> BRACKS
            T.LBRACE -> BRACES
            else -> null
        }

        fun fromToken(token: IElementType): MacroBraces? = when (token) {
            T.LPAREN, T.RPAREN -> PARENS
            T.LBRACK, T.RBRACK -> BRACKS
            T.LBRACE, T.RBRACE -> BRACES
            else -> null
        }

        fun fromTokenOrFail(token: IElementType): MacroBraces = fromToken(token) ?: error("Not a brace: $token")
    }

    val needsSemicolon: Boolean get() = this != BRACES
}

class RsElementType(
    debugName: String,
) : IElementType(debugName, RsLanguage)
