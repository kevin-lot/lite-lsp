package me.kevinlot.lite.python.ide

import com.intellij.lang.Commenter
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.python.parser.PyParserDefinition
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.psi.PyTarget
import me.kevinlot.lite.python.upstream.lexer.PythonHighlightingLexer
import me.kevinlot.lite.python.upstream.lexer.PythonLexer
import me.kevinlot.lite.python.upstream.psi.LanguageLevel
import java.util.concurrent.ConcurrentHashMap
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import me.kevinlot.lite.python.upstream.PyElementTypes as E
import me.kevinlot.lite.python.upstream.PyTokenTypes as T

class PyBraceMatcher :
    LiteBraceMatcher(Triple(T.LBRACE, T.RBRACE, false), Triple(T.LBRACKET, T.RBRACKET, false), Triple(T.LPAR, T.RPAR, false))

class PyCommenter : Commenter {
    override fun getBlockCommentPrefix(): String? = null

    override fun getBlockCommentSuffix(): String? = null

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null

    override fun getLineCommentPrefix() = "#"
}

class PyFindUsagesProvider :
    LiteFindUsagesProvider(::PythonLexer, TokenSet.create(T.IDENTIFIER), PyParserDefinition.COMMENTS, T.STRING_NODES) {
    override fun isDeclaration(element: PsiElement) = element is PyNamedDecl

    override fun kindOf(element: PsiElement) = when {
        element is PyClass -> "class"
        element is PyFunction && element.containingClass != null -> "method"
        element is PyFunction -> "function"
        element is PyTarget && element.qualifier != null -> "attribute"
        element is PyTarget -> "variable"
        element.node.elementType == E.NAMED_PARAMETER -> "parameter"
        else -> "name"
    }
}

/** Structural coloring: no resolve, cheap. */
class PyHighlightingAnnotator : Annotator {
    private companion object {
        val SELF = setOf("self", "cls")
    }

    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when {
            element is PyClass -> holder.color(element.nameIdentifier, PyColors.CLASS)
            element is PyFunction -> holder.color(element.nameIdentifier, PyColors.FUNCTION_DECL)
            element.node.elementType == E.DECORATOR_CALL -> {
                val decorator = element.children.firstOrNull { it is PyReferenceExpr } ?: element
                holder.color(decorator, PyColors.DECORATOR)
            }
            element is PyReferenceExpr && element.qualifier == null && element.referencedName in SELF -> {
                holder.color(element, PyColors.SELF)
            }
            element is PyNamedDecl && element.node.elementType == E.NAMED_PARAMETER && element.name in SELF -> {
                holder.color(element.nameIdentifier, PyColors.SELF)
            }
            element is PyNamedDecl && element.node.elementType == E.NAMED_PARAMETER -> {
                holder.color(element.nameIdentifier, PyColors.PARAMETER)
            }
            element is PyReferenceExpr &&
                element.parent?.node?.elementType == E.CALL_EXPRESSION &&
                element.parent.firstChild == element -> {
                val name = element.referencedName ?: return
                val color = if (name.first().isUpperCase()) PyColors.CLASS else PyColors.FUNCTION_CALL
                holder.color(element.nameElement, color)
            }
        }
    }
}

class PyNamesValidator :
    LiteNamesValidator(
        setOf(
            "False",
            "None",
            "True",
            "and",
            "as",
            "assert",
            "async",
            "await",
            "break",
            "class",
            "continue",
            "def",
            "del",
            "elif",
            "else",
            "except",
            "finally",
            "for",
            "from",
            "global",
            "if",
            "import",
            "in",
            "is",
            "lambda",
            "nonlocal",
            "not",
            "or",
            "pass",
            "raise",
            "return",
            "try",
            "while",
            "with",
            "yield",
        ),
    )

class PyRefactoringSupportProvider :
    LiteRefactoringSupport(
        local = { it is PyNamedDecl && it.useScope is LocalSearchScope },
        member = { it is PyNamedDecl },
    )

class PySyntaxHighlighter : SyntaxHighlighterBase() {
    private companion object {
        val KEYWORD_TOKENS = ConcurrentHashMap<IElementType, Boolean>()

        // The token's toString() builds a new string: asked once per token type, not once per token.
        fun isKeyword(t: IElementType): Boolean = KEYWORD_TOKENS.computeIfAbsent(t) { it.toString().endsWith("_KEYWORD") }
    }

    override fun getHighlightingLexer(): Lexer {
        val level = LanguageLevel.getLatest()
        return PythonHighlightingLexer(level)
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key =
            when {
                t == T.DOCSTRING -> PyColors.DOCSTRING
                t in T.STRING_NODES || t in T.FSTRING_TOKENS -> PyColors.STRING
                t in T.NUMERIC_LITERALS -> PyColors.NUMBER
                t == T.END_OF_LINE_COMMENT -> PyColors.COMMENT
                t == T.LBRACE || t == T.RBRACE -> PyColors.BRACES
                t == T.LBRACKET || t == T.RBRACKET -> PyColors.BRACKETS
                t == T.LPAR || t == T.RPAR -> PyColors.PARENTHESES
                isKeyword(t) || t in T.BOOL_LITERALS || t == T.NONE_KEYWORD -> PyColors.KEYWORD
                t in T.OPERATIONS -> PyColors.OPERATOR
                else -> null
            }
        return pack(key)
    }
}

class PySyntaxHighlighterFactory : LiteHighlighterFactory(::PySyntaxHighlighter)

object PyColors : LiteColors("PY") {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val NUMBER = key("NUMBER", C.NUMBER)
    val STRING = key("STRING", C.STRING)
    val DOCSTRING = key("DOCSTRING", C.DOC_COMMENT)
    val COMMENT = key("COMMENT", C.LINE_COMMENT)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("BRACES", C.BRACES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val PARENTHESES = key("PARENTHESES", C.PARENTHESES)
    val CLASS = key("CLASS", C.CLASS_NAME)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val DECORATOR = key("DECORATOR", C.METADATA)
    val SELF = key("SELF", C.KEYWORD)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
}
