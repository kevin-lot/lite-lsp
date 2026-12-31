package me.kevinlot.lite.rust.ide

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.rust.lexer.RsLexer
import me.kevinlot.lite.rust.lexer.RsTokens as T
import me.kevinlot.lite.rust.parser.RsElementTypes as E
import me.kevinlot.lite.rust.psi.RS_EXPRS
import me.kevinlot.lite.rust.psi.RsNamedElement
import me.kevinlot.lite.rust.psi.RsPath
import me.kevinlot.lite.rust.psi.child
import me.kevinlot.lite.rust.psi.elementType

class RsBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LBRACK, T.RBRACK, false),
    BracePair(T.LPAREN, T.RPAREN, false),
)

class RsCommenter : LiteCStyleCommenter()

/**
 * Syntax-based coloring that the lexer cannot do (declarations, calls, types, macros, attributes). Purely structural:
 * no resolve, so it stays cheap on big files.
 */
class RsHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        val name = (element as? RsNamedElement)?.nameIdentifier
        val (target, color) = when (element.elementType) {
            E.CONSTANT -> Colored(name, RsColors.CONSTANT)
            E.ENUM_VARIANT -> Colored(name, RsColors.ENUM_VARIANT)
            E.FIELD_LOOKUP,
            E.STRUCT_LITERAL_FIELD -> Colored(element.child(T.IDENT), RsColors.FIELD)
            E.FUNCTION -> Colored(name, RsColors.FUNCTION_DECL)
            E.MACRO -> Colored(name, RsColors.MACRO)
            E.MACRO_CALL -> Colored(element.child(E.PATH), RsColors.MACRO)
            E.METHOD_CALL -> Colored(
                element.child(T.IDENT),
                RsColors.METHOD_CALL,
            )
            E.NAMED_FIELD_DECL -> Colored(name, RsColors.FIELD)
            E.OUTER_ATTR,
            E.INNER_ATTR -> Colored(element, RsColors.ATTRIBUTE)
            E.PATH -> pathColor(element as RsPath)
            E.SELF_PARAMETER -> Colored(
                element.child(T.kw("self")),
                RsColors.SELF,
            )
            E.STRUCT_ITEM,
            E.ENUM_ITEM,
            E.TRAIT_ITEM,
            E.TYPE_ALIAS -> Colored(name, RsColors.TYPE)
            E.TYPE_PARAMETER -> Colored(name, RsColors.TYPE_PARAMETER)
            T.SOFT_KEYWORD -> Colored(element, RsColors.KEYWORD)
            else -> return
        }
        target ?: return
        holder
            .newSilentAnnotation(HighlightSeverity.INFORMATION)
            .range(target)
            .textAttributes(color)
            .create()
    }

    private fun calleeColor(capitalized: Boolean): TextAttributesKey {
        if (capitalized) return RsColors.TYPE
        return RsColors.FUNCTION_CALL
    }

    /** Type-like paths (`Vec<T>`, `Foo::new`) and calls (`foo()`), from syntax only. */
    private fun pathColor(path: RsPath): Colored {
        val id = path.identifier ?: return Colored(null, RsColors.TYPE)
        val parent = path.parent
        val name = id.text
        val capitalized = name
            .first()
            .isUpperCase()
        return when {
            parent.isA(E.PATH_TYPE) -> Colored(id, RsColors.TYPE)
            parent.isA(E.PATH_EXPR) && parent.parent.isA(E.CALL_EXPR) && parent.parent.child(RS_EXPRS) == parent -> {
                val color = calleeColor(capitalized)
                Colored(id, color)
            }
            parent is RsPath -> Colored(id.takeIf { capitalized }, RsColors.TYPE)
            else -> {
                val constant = name.length > 1 && name.all { it.isUpperCase() || it == '_' || it.isDigit() }
                Colored(
                    id.takeIf { constant },
                    RsColors.CONSTANT,
                )
            }
        }
    }

    /** The [element] to color, null for none. */
    private data class Colored(
        val element: PsiElement?,
        val color: TextAttributesKey,
    )
}

class RsSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return RsLexer()
    }

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> {
        val color = colorFor(tokenType)
        return pack(color)
    }

    private fun colorFor(t: IElementType): TextAttributesKey? {
        return when (t) {
            T.BLOCK_COMMENT -> RsColors.BLOCK_COMMENT
            T.BOOLEAN,
            in T.KEYWORD_SET -> RsColors.KEYWORD
            T.BYTE,
            T.CHARACTER -> RsColors.CHAR
            T.COMMA -> RsColors.COMMA
            T.DOC_COMMENT -> RsColors.DOC_COMMENT
            T.DOT -> RsColors.DOT
            T.FLOAT,
            T.INTEGER -> RsColors.NUMBER
            T.IDENT -> RsColors.IDENTIFIER
            T.LBRACE,
            T.RBRACE -> RsColors.BRACES
            T.LBRACK,
            T.RBRACK -> RsColors.BRACKETS
            T.LPAREN,
            T.RPAREN -> RsColors.PARENTHESES
            T.LIFETIME -> RsColors.LIFETIME
            T.LINE_COMMENT -> RsColors.LINE_COMMENT
            T.SEMI -> RsColors.SEMICOLON
            in T.OPERATOR_SET -> RsColors.OPERATOR
            in T.STRINGS -> RsColors.STRING
            TokenType.BAD_CHARACTER -> RsColors.BAD_CHAR
            else -> null
        }
    }
}

class RsSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::RsSyntaxHighlighter,
)

/** Color keys, mapped onto the theme's defaults so every color scheme works out of the box. */
object RsColors : LiteColors(
    "RS",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val IDENTIFIER = key("IDENTIFIER", C.IDENTIFIER)
    val NUMBER = key("NUMBER", C.NUMBER)
    val STRING = key("STRING", C.STRING)
    val CHAR = key("CHAR", C.STRING)
    val LINE_COMMENT = key("LINE_COMMENT", C.LINE_COMMENT)
    val BLOCK_COMMENT = key("BLOCK_COMMENT", C.BLOCK_COMMENT)
    val DOC_COMMENT = key("DOC_COMMENT", C.DOC_COMMENT)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("BRACES", C.BRACES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val PARENTHESES = key("PARENTHESES", C.PARENTHESES)
    val SEMICOLON = key("SEMICOLON", C.SEMICOLON)
    val COMMA = key("COMMA", C.COMMA)
    val DOT = key("DOT", C.DOT)
    val LIFETIME = key("LIFETIME", C.LABEL)
    val BAD_CHAR = key(
        "BAD_CHAR",
        HighlighterColors.BAD_CHARACTER,
    )

    // Semantic (annotator)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val METHOD_CALL = key("METHOD_CALL", C.INSTANCE_METHOD)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val TYPE = key("TYPE", C.CLASS_NAME)
    val TYPE_PARAMETER = key("TYPE_PARAMETER", C.CLASS_REFERENCE)
    val FIELD = key("FIELD", C.INSTANCE_FIELD)
    val CONSTANT = key("CONSTANT", C.CONSTANT)
    val ENUM_VARIANT = key("ENUM_VARIANT", C.STATIC_FIELD)
    val MACRO = key("MACRO", C.METADATA)
    val ATTRIBUTE = key("ATTRIBUTE", C.METADATA)
    val SELF = key("SELF", C.KEYWORD)
    val MUT_BINDING = key("MUT_BINDING", C.LOCAL_VARIABLE)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
}
