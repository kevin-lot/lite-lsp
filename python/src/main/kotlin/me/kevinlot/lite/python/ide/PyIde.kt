package me.kevinlot.lite.python.ide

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
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteCommenter
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.python.lexer.PyLexer
import me.kevinlot.lite.python.lexer.PyTokens as T
import me.kevinlot.lite.python.parser.PyElementTypes as E
import me.kevinlot.lite.python.psi.PyClass
import me.kevinlot.lite.python.psi.PyFunction
import me.kevinlot.lite.python.psi.PyNamedDecl
import me.kevinlot.lite.python.psi.PyReferenceExpr
import me.kevinlot.lite.python.psi.PyTarget
import me.kevinlot.lite.python.resolve.PyInheritance

class PyBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, false),
    BracePair(T.LBRACKET, T.RBRACKET, false),
    BracePair(T.LPAR, T.RPAR, false),
)

class PyCommenter : LiteCommenter(
    "#",
    null,
)

class PyFindUsagesProvider : LiteFindUsagesProvider(
    ::PyLexer,
    TokenSet.create(T.IDENTIFIER),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is PyNamedDecl
    }

    override fun kindOf(element: PsiElement): String {
        return when {
            element is PyClass -> "class"
            element is PyFunction && element.containingClass != null -> "method"
            element is PyFunction -> "function"
            element is PyTarget && element.qualifier != null -> "attribute"
            element is PyTarget -> "variable"
            element.node.elementType == E.NAMED_PARAMETER -> "parameter"
            else -> "name"
        }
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
            element is PyFunction -> holder.color(
                element.nameIdentifier,
                PyColors.FUNCTION_DECL,
            )
            element.node.elementType == E.DECORATOR_CALL -> {
                val decorator = element
                    .children
                    .firstOrNull { it is PyReferenceExpr }
                    ?: element
                holder.color(decorator, PyColors.DECORATOR)
            }
            element is PyReferenceExpr && element.qualifier == null && element.referencedName in SELF -> {
                holder.color(element, PyColors.SELF)
            }
            element is PyNamedDecl && element.node.elementType == E.NAMED_PARAMETER && element.name in SELF -> {
                holder.color(element.nameIdentifier, PyColors.SELF)
            }
            element is PyNamedDecl && element.node.elementType == E.NAMED_PARAMETER -> {
                holder.color(
                    element.nameIdentifier,
                    PyColors.PARAMETER,
                )
            }
            element is PyReferenceExpr
                && element.parent?.node?.elementType == E.CALL_EXPRESSION
                && element.parent.firstChild == element -> {
                val name = element.referencedName ?: return
                val color = if (name.first().isUpperCase()) PyColors.CLASS else PyColors.FUNCTION_CALL
                holder.color(element.nameElement, color)
            }
        }
    }
}

class PyNamesValidator : LiteNamesValidator(
    T.KEYWORDS.keys,
)

class PyRefactoringSupportProvider : LiteRefactoringSupport(
    hierarchy = PyInheritance,
    local = { it is PyNamedDecl && it.useScope is LocalSearchScope },
    member = { it is PyNamedDecl },
)

class PySyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return PyLexer()
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when {
            t == T.DOCSTRING -> PyColors.DOCSTRING
            t in T.STRINGS || t in T.FSTRINGS -> PyColors.STRING
            t == T.NUMBER -> PyColors.NUMBER
            t == T.COMMENT -> PyColors.COMMENT
            t == T.LBRACE || t == T.RBRACE -> PyColors.BRACES
            t == T.LBRACKET || t == T.RBRACKET -> PyColors.BRACKETS
            t == T.LPAR || t == T.RPAR -> PyColors.PARENTHESES
            t in T.KEYWORD_SET -> PyColors.KEYWORD
            t in T.OPERATOR_SET -> PyColors.OPERATOR
            else -> null
        }
        return pack(key)
    }
}

class PySyntaxHighlighterFactory : LiteHighlighterFactory(
    ::PySyntaxHighlighter,
)

object PyColors : LiteColors(
    "PY",
) {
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
