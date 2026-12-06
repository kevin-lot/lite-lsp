package me.kevinlot.lite.lua

import com.intellij.lang.Commenter
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.refactoring.RefactoringSupportProvider
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.color
import me.kevinlot.lite.lua.upstream.LuaLanguageLevel
import me.kevinlot.lite.lua.upstream.LuaLexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import me.kevinlot.lite.lua.upstream.LuaTypes as T

class LuaBraceMatcher :
    LiteBraceMatcher(Triple(T.LCURLY, T.RCURLY, true), Triple(T.LPAREN, T.RPAREN, false), Triple(T.LBRACK, T.RBRACK, false))

class LuaCommenter : Commenter {
    override fun getBlockCommentPrefix() = "--[["

    override fun getBlockCommentSuffix() = "]]"

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null

    override fun getLineCommentPrefix() = "--"
}

class LuaFindUsagesProvider :
    LiteFindUsagesProvider({
        LuaLexer(LuaLanguageLevel.LUA54)
    }, TokenSet.create(T.ID), LuaTokens.COMMENTS, LuaTokens.STRINGS) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is LuaNameDecl ||
            element is LuaTableField ||
            element is LuaDocDeclaration ||
            (element is LuaNameRef && element.isGlobalDefinition) ||
            (element is LuaFieldAccess && element.isDefinitionSite)
    }

    override fun kindOf(element: PsiElement) = when {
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

/** Structure only (no resolve): declared functions, called names, parameters, fields, `self`, labels. */
class LuaHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element) {
            is LuaNameDecl -> {
                when {
                    element.isLocalFunction -> holder.color(element.nameIdentifier, LuaColors.FUNCTION_DECL)
                    element.isParameter -> holder.color(element.nameIdentifier, LuaColors.PARAMETER)
                    element.isLabel -> holder.color(element.nameIdentifier, LuaColors.LABEL)
                }
            }
            is LuaIndexExpr -> {
                holder.color(
                    element.field,
                    when {
                        element.isFunctionName -> LuaColors.FUNCTION_DECL
                        element.parent is LuaCall && element.parent.firstChild == element -> LuaColors.FUNCTION_CALL
                        else -> LuaColors.FIELD
                    },
                )
            }
            is LuaNameRef -> {
                when {
                    element.name == "self" -> holder.color(element.nameToken, LuaColors.SELF)
                    element.isFunctionName -> holder.color(element.nameToken, LuaColors.FUNCTION_DECL)
                    element.parent is LuaCall && element.parent.firstChild == element -> {
                        holder.color(element.nameToken, LuaColors.FUNCTION_CALL)
                    }
                    element.isGoto -> holder.color(element.nameToken, LuaColors.LABEL)
                }
            }
            is LuaTableField -> holder.color(element.nameIdentifier, LuaColors.FIELD)
        }
    }
}

class LuaNamesValidator : LiteNamesValidator(LuaTokens.KEYWORDS.types.map { it.toString() }.toSet())

class LuaRefactoringSupportProvider : RefactoringSupportProvider() {
    override fun isInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ) = element is LuaNameDecl && element.useScope is LocalSearchScope

    override fun isMemberInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ) = element is LuaNameDecl || element is LuaNameRef || element is LuaIndexExpr || element is LuaTableField
}

class LuaSyntaxHighlighter : SyntaxHighlighterBase() {
    private companion object {
        val OPERATORS = TokenSet.create(
            T.PLUS,
            T.MINUS,
            T.MULT,
            T.DIV,
            T.DOUBLE_DIV,
            T.MOD,
            T.EXP,
            T.GETN,
            T.BIT_AND,
            T.BIT_TILDE,
            T.BIT_OR,
            T.BIT_LTLT,
            T.BIT_RTRT,
            T.EQ,
            T.NE,
            T.LT,
            T.LE,
            T.GT,
            T.GE,
            T.CONCAT,
            T.ASSIGN,
        )
    }

    override fun getHighlightingLexer(): Lexer = LuaLexer(LuaLanguageLevel.LUA54)

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        return pack(
            when (t) {
                in LuaTokens.KEYWORDS -> LuaColors.KEYWORD
                in LuaTokens.COMMENTS -> LuaColors.COMMENT
                T.STRING -> LuaColors.STRING
                T.NUMBER -> LuaColors.NUMBER
                in OPERATORS -> LuaColors.OPERATOR
                T.LCURLY, T.RCURLY -> LuaColors.BRACES
                T.LPAREN, T.RPAREN -> LuaColors.PARENS
                T.LBRACK, T.RBRACK -> LuaColors.BRACKETS
                T.DOUBLE_COLON -> LuaColors.LABEL
                else -> null
            },
        )
    }
}

class LuaSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter = LuaSyntaxHighlighter()
}

object LuaColors {
    val KEYWORD = key("LUA_KEYWORD", C.KEYWORD)
    val COMMENT = key("LUA_COMMENT", C.LINE_COMMENT)
    val STRING = key("LUA_STRING", C.STRING)
    val NUMBER = key("LUA_NUMBER", C.NUMBER)
    val OPERATOR = key("LUA_OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("LUA_BRACES", C.BRACES)
    val PARENS = key("LUA_PARENS", C.PARENTHESES)
    val BRACKETS = key("LUA_BRACKETS", C.BRACKETS)
    val FUNCTION_DECL = key("LUA_FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("LUA_FUNCTION_CALL", C.FUNCTION_CALL)
    val PARAMETER = key("LUA_PARAMETER", C.PARAMETER)
    val FIELD = key("LUA_FIELD", C.INSTANCE_FIELD)
    val GLOBAL = key("LUA_GLOBAL", C.GLOBAL_VARIABLE)
    val SELF = key("LUA_SELF", C.KEYWORD)
    val LABEL = key("LUA_LABEL", C.LABEL)

    private fun key(
        n: String,
        f: TextAttributesKey,
    ) = createTextAttributesKey(n, f)
}
