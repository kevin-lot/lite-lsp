package me.kevinlot.lite.kotlin.ide

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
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
import me.kevinlot.lite.core.color
import me.kevinlot.lite.kotlin.lexer.KtLexer
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.parser.KtElementTypes as E
import me.kevinlot.lite.kotlin.psi.KtClass
import me.kevinlot.lite.kotlin.psi.KtEnumEntry
import me.kevinlot.lite.kotlin.psi.KtFunction
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import me.kevinlot.lite.kotlin.psi.KtObjectDeclaration
import me.kevinlot.lite.kotlin.psi.KtParameter
import me.kevinlot.lite.kotlin.psi.KtProperty
import me.kevinlot.lite.kotlin.psi.KtTypeAlias
import me.kevinlot.lite.kotlin.psi.KtTypeParameter

class KtBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LBRACK, T.RBRACK, false),
    BracePair(T.LPAREN, T.RPAREN, false),
)

class KtCommenter : LiteCStyleCommenter()

/** Structural coloring (declarations, calls, types, annotations, soft keywords): no resolve, stays cheap. */
class KtHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        val type = element.node.elementType
        when {
            // Soft and modifier keywords are identifiers for the lexer (`data`, `override`, `get`, `by`…).
            type in T.SOFT_KEYWORD_SET -> holder.color(element, KtColors.KEYWORD)
            element is KtClass || element is KtObjectDeclaration || element is KtTypeAlias -> {
                holder.color(element.nameIdentifier, KtColors.CLASS)
            }
            element is KtTypeParameter -> holder.color(
                element.nameIdentifier,
                KtColors.TYPE_PARAMETER,
            )
            element is KtFunction -> holder.color(
                element.nameIdentifier,
                KtColors.FUNCTION_DECL,
            )
            element is KtProperty && !element.isLocal && element.hasModifier(T.kw("const")) -> {
                holder.color(
                    element.nameIdentifier,
                    KtColors.CONSTANT,
                )
            }
            element is KtProperty && !element.isLocal -> holder.color(
                element.nameIdentifier,
                KtColors.PROPERTY,
            )
            element is KtParameter && element.isProperty -> holder.color(
                element.nameIdentifier,
                KtColors.PROPERTY,
            )
            element is KtEnumEntry -> holder.color(
                element.nameIdentifier,
                KtColors.CONSTANT,
            )
            type == E.ANNOTATION_ENTRY -> holder.color(element, KtColors.ANNOTATION)
            type == E.LABEL -> holder.color(element, KtColors.LABEL)
            element is KtNameReferenceExpression -> reference(element, holder)
        }
    }

    private fun reference(
        ref: KtNameReferenceExpression,
        holder: AnnotationHolder,
    ) {
        val parent = ref.parent ?: return
        val name = ref.referencedName ?: return
        when {
            parent.node.elementType == E.USER_TYPE -> holder.color(ref.identifier, KtColors.CLASS)
            parent.node.elementType == E.CALL_EXPRESSION && parent.firstChild == ref && name.first().isUpperCase() -> {
                holder.color(ref.identifier, KtColors.CLASS)
            }
            parent.node.elementType == E.CALL_EXPRESSION && parent.firstChild == ref -> holder.color(
                ref.identifier,
                KtColors.FUNCTION_CALL,
            )
        }
    }
}

class KtSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return KtLexer()
    }

    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> {
        return pack(colorFor(tokenType))
    }

    private fun colorFor(t: IElementType): TextAttributesKey? {
        return when (t) {
            in T.KEYWORD_SET -> KtColors.KEYWORD
            T.INTEGER,
            T.FLOAT -> KtColors.NUMBER
            T.CHARACTER,
            T.STRING_BEGIN,
            T.STRING_END,
            T.STRING_TEXT -> KtColors.STRING
            T.ESCAPE -> KtColors.ESCAPE
            T.DOLLAR -> KtColors.TEMPLATE
            T.LINE_COMMENT,
            T.SHEBANG -> KtColors.LINE_COMMENT
            T.BLOCK_COMMENT -> KtColors.BLOCK_COMMENT
            T.DOC_COMMENT -> KtColors.DOC_COMMENT
            T.LBRACE,
            T.RBRACE -> KtColors.BRACES
            T.LBRACK,
            T.RBRACK -> KtColors.BRACKETS
            T.LPAREN,
            T.RPAREN -> KtColors.PARENTHESES
            T.COMMA -> KtColors.COMMA
            T.DOT -> KtColors.DOT
            T.SEMI -> KtColors.SEMICOLON
            TokenType.BAD_CHARACTER -> KtColors.BAD_CHAR
            in T.OPERATOR_SET -> KtColors.OPERATOR
            else -> null
        }
    }
}

class KtSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::KtSyntaxHighlighter,
)

object KtColors : LiteColors(
    "KT",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val NUMBER = key("NUMBER", C.NUMBER)
    val STRING = key("STRING", C.STRING)
    val ESCAPE = key("ESCAPE", C.VALID_STRING_ESCAPE)
    val TEMPLATE = key("TEMPLATE", C.KEYWORD)
    val LINE_COMMENT = key("LINE_COMMENT", C.LINE_COMMENT)
    val BLOCK_COMMENT = key("BLOCK_COMMENT", C.BLOCK_COMMENT)
    val DOC_COMMENT = key("DOC_COMMENT", C.DOC_COMMENT)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("BRACES", C.BRACES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val PARENTHESES = key("PARENTHESES", C.PARENTHESES)
    val COMMA = key("COMMA", C.COMMA)
    val DOT = key("DOT", C.DOT)
    val SEMICOLON = key("SEMICOLON", C.SEMICOLON)
    val BAD_CHAR = key(
        "BAD_CHAR",
        HighlighterColors.BAD_CHARACTER,
    )
    val LABEL = key("LABEL", C.LABEL)

    val CLASS = key("CLASS", C.CLASS_NAME)
    val TYPE_PARAMETER = key("TYPE_PARAMETER", C.CLASS_REFERENCE)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val PROPERTY = key("PROPERTY", C.INSTANCE_FIELD)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
    val ANNOTATION = key("ANNOTATION", C.METADATA)
    val CONSTANT = key("CONSTANT", C.CONSTANT)
}
