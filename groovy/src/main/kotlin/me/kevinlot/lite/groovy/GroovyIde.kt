package me.kevinlot.lite.groovy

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
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.groovy.GroovyElementTypes as E
import me.kevinlot.lite.groovy.GroovyTokens as T

class GroovyBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LPAREN, T.RPAREN, false),
    BracePair(T.LBRACK, T.RBRACK, false),
)

class GroovyCommenter : LiteCStyleCommenter()

class GroovyFindUsagesProvider : LiteFindUsagesProvider(
    ::GroovyLexer,
    TokenSet.create(T.IDENT),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is GroovyNamed || (element is GroovyNameRef && element.isBindingDefinition)
    }

    override fun kindOf(element: PsiElement): String {
        return when {
            element is GroovyClass -> "class"
            element is GroovyMethod -> "method"
            element is GroovyEnumConstant -> "enum constant"
            element is GroovyVariable && element.isParameter -> "parameter"
            element is GroovyVariable && element.isField -> "field"
            element is GroovyNameRef -> "script binding"
            else -> "variable"
        }
    }
}

/** Structure only (no resolve): declarations, called names, types, annotations and labels. */
class GroovyHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element) {
            is GroovyClass -> holder.color(
                element.nameIdentifier,
                GroovyColors.CLASS,
            )
            is GroovyMethod -> holder.color(
                element.nameIdentifier,
                GroovyColors.FUNCTION_DECL,
            )
            is GroovyEnumConstant -> holder.color(
                element.nameIdentifier,
                GroovyColors.CONSTANT,
            )
            is GroovyVariable -> {
                when {
                    element.isParameter -> holder.color(
                        element.nameIdentifier,
                        GroovyColors.PARAMETER,
                    )
                    element.isField -> holder.color(
                        element.nameIdentifier,
                        GroovyColors.FIELD,
                    )
                }
            }
            is GroovyType -> if (element.reference != null) holder.color(element.nameElement, GroovyColors.TYPE)
            is GroovyNameRef -> if (element.isCallee && !element.isThis && !element.isSuper) holder.color(
                element,
                GroovyColors.FUNCTION_CALL,
            )
            is GroovyMember -> {
                val color = if (element.isCallee) GroovyColors.FUNCTION_CALL else GroovyColors.FIELD
                holder.color(element.nameElement, color)
            }
            else -> annotateByType(element, holder)
        }
    }

    private fun annotateByType(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element.node.elementType) {
            E.ANNOTATION -> holder.color(element, GroovyColors.ANNOTATION)
            E.ARGUMENT_LABEL -> {
                val label = element
                    .firstChild
                    ?.takeIf { it.isA(T.IDENT) }
                holder.color(label, GroovyColors.LABEL)
            }
            E.LABELED_STATEMENT -> holder.color(element.firstChild, GroovyColors.LABEL)
        }
    }
}

class GroovyNamesValidator : LiteNamesValidator(
    T.KEYWORDS.keys,
)

class GroovyRefactoringSupportProvider : LiteRefactoringSupport(
    local = { it is GroovyVariable && it.useScope is LocalSearchScope },
    member = { it is GroovyNamed || it is GroovyNameRef },
)

class GroovySyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return GroovyLexer()
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when (t) {
            T.BLOCK_COMMENT -> GroovyColors.BLOCK_COMMENT
            T.DOC_COMMENT -> GroovyColors.DOC_COMMENT
            T.DOLLAR -> GroovyColors.INTERPOLATION
            T.LBRACE,
            T.RBRACE -> GroovyColors.BRACES
            T.LBRACK,
            T.RBRACK -> GroovyColors.BRACKETS
            T.LINE_COMMENT,
            T.SHEBANG -> GroovyColors.LINE_COMMENT
            T.LPAREN,
            T.RPAREN -> GroovyColors.PARENS
            T.NUMBER -> GroovyColors.NUMBER
            in T.KEYWORD_SET -> GroovyColors.KEYWORD
            in T.OPERATOR_SET -> GroovyColors.OPERATOR
            in T.STRINGS -> GroovyColors.STRING
            else -> null
        }
        return pack(key)
    }
}

class GroovySyntaxHighlighterFactory : LiteHighlighterFactory(
    ::GroovySyntaxHighlighter,
)

object GroovyColors : LiteColors(
    "GROOVY",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val LINE_COMMENT = key("LINE_COMMENT", C.LINE_COMMENT)
    val BLOCK_COMMENT = key("BLOCK_COMMENT", C.BLOCK_COMMENT)
    val DOC_COMMENT = key("DOC_COMMENT", C.DOC_COMMENT)
    val STRING = key("STRING", C.STRING)
    val INTERPOLATION = key("INTERPOLATION", C.VALID_STRING_ESCAPE)
    val NUMBER = key("NUMBER", C.NUMBER)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("BRACES", C.BRACES)
    val PARENS = key("PARENS", C.PARENTHESES)
    val BRACKETS = key("BRACKETS", C.BRACKETS)
    val ANNOTATION = key("ANNOTATION", C.METADATA)
    val CLASS = key("CLASS", C.CLASS_NAME)
    val TYPE = key("TYPE", C.CLASS_REFERENCE)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("FUNCTION_CALL", C.FUNCTION_CALL)
    val PARAMETER = key("PARAMETER", C.PARAMETER)
    val FIELD = key("FIELD", C.INSTANCE_FIELD)
    val CONSTANT = key("CONSTANT", C.CONSTANT)
    val LABEL = key("LABEL", C.LABEL)
}
