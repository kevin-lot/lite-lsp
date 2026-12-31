package me.kevinlot.lite.lua

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteCommenter
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.lua.LuaTokens as T

class LuaBraceMatcher : LiteBraceMatcher(
    BracePair(T.LCURLY, T.RCURLY, true),
    BracePair(T.LPAREN, T.RPAREN, false),
    BracePair(T.LBRACK, T.RBRACK, false),
)

class LuaCommenter : LiteCommenter(
    "--",
    BlockComment("--[[", "]]"),
)

class LuaFindUsagesProvider : LiteFindUsagesProvider(
    ::LuaLexer,
    TokenSet.create(T.ID),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is LuaNameDecl
            || element is LuaTableField
            || element is LuaDocDeclaration
            || (element is LuaNameRef && element.isGlobalDefinition)
            || (element is LuaFieldAccess && element.isDefinitionSite)
    }

    override fun kindOf(element: PsiElement): String {
        return when {
            element is LuaDocDeclaration && element.tag == LuaTag.CLASS -> "class"
            element is LuaFieldAccess && element.isGlobalDefinition -> "global"
            element is LuaNameDecl && element.isParameter -> "parameter"
            element is LuaNameDecl && element.isLabel -> "label"
            element is LuaNameDecl && element.isLocalFunction -> "local function"
            element is LuaNameDecl -> "local"
            element is LuaNameRef -> "global"
            else -> "field"
        }
    }
}

/** Structure only (no resolve): declared functions, called names, parameters, fields, `self`, labels. */
class LuaHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element) {
            is LuaNameDecl -> {
                when {
                    element.isLocalFunction -> holder.color(
                        element.nameIdentifier,
                        LuaColors.FUNCTION_DECL,
                    )
                    element.isParameter -> holder.color(
                        element.nameIdentifier,
                        LuaColors.PARAMETER,
                    )
                    element.isLabel -> holder.color(element.nameIdentifier, LuaColors.LABEL)
                }
            }
            is LuaIndexExpr -> {
                val color = when {
                    element.isFunctionName -> LuaColors.FUNCTION_DECL
                    isCallee(element) -> LuaColors.FUNCTION_CALL
                    else -> LuaColors.FIELD
                }
                holder.color(element.field, color)
            }
            is LuaNameRef -> {
                when {
                    element.name == "self" -> holder.color(element.nameToken, LuaColors.SELF)
                    element.isFunctionName -> holder.color(
                        element.nameToken,
                        LuaColors.FUNCTION_DECL,
                    )
                    isCallee(element) -> holder.color(
                        element.nameToken,
                        LuaColors.FUNCTION_CALL,
                    )
                    element.isGoto -> holder.color(element.nameToken, LuaColors.LABEL)
                }
            }
            is LuaTableField -> holder.color(element.nameIdentifier, LuaColors.FIELD)
        }
    }

    private fun isCallee(element: PsiElement): Boolean {
        return (element.parent as? LuaCall)?.callee == element
    }
}

class LuaNamesValidator : LiteNamesValidator(
    T.KEYWORDS.keys,
)

class LuaRefactoringSupportProvider : LiteRefactoringSupport(
    local = { it is LuaNameDecl && it.useScope is LocalSearchScope },
    member = { it is LuaNameDecl || it is LuaNameRef || it is LuaIndexExpr || it is LuaTableField },
)

class LuaSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return LuaLexer()
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when (t) {
            in T.KEYWORD_SET -> LuaColors.KEYWORD
            in T.COMMENTS -> LuaColors.COMMENT
            T.STRING -> LuaColors.STRING
            T.NUMBER -> LuaColors.NUMBER
            in T.OPERATOR_SET -> LuaColors.OPERATOR
            T.LCURLY,
            T.RCURLY -> LuaColors.BRACES
            T.LPAREN,
            T.RPAREN -> LuaColors.PARENS
            T.LBRACK,
            T.RBRACK -> LuaColors.BRACKETS
            T.DOUBLE_COLON -> LuaColors.LABEL
            else -> null
        }
        return pack(key)
    }
}

class LuaSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::LuaSyntaxHighlighter,
)

object LuaColors : LiteColors(
    "LUA",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val COMMENT = key("COMMENT", C.LINE_COMMENT)
    val STRING = key("STRING", C.STRING)
    val NUMBER = key("NUMBER", C.NUMBER)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("BRACES", C.BRACES)
    val PARENS = key("PARENS", C.PARENTHESES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
    val FIELD = key("FIELD", C.INSTANCE_FIELD)
    val SELF = key("SELF", C.KEYWORD)
    val LABEL = key("LABEL", C.LABEL)
}
