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
import me.kevinlot.lite.groovy.upstream.lexer.GroovyLexer
import me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes as G

class GroovyBraceMatcher : LiteBraceMatcher(
    BracePair(G.T_LBRACE, G.T_RBRACE, true),
    BracePair(G.T_LPAREN, G.T_RPAREN, false),
    BracePair(G.T_LBRACK, G.T_RBRACK, false),
)

class GroovyCommenter : LiteCStyleCommenter()

class GroovyFindUsagesProvider : LiteFindUsagesProvider(
    ::GroovyLexer,
    TokenSet.create(G.IDENTIFIER),
    GroovyParserDefinition.COMMENTS,
    TokenSet.orSet(GroovyTokens.STRINGS, TokenSet.create(G.GSTRING_CONTENT)),
) {
    override fun isDeclaration(element: PsiElement) = element is GroovyNamed || (element is GroovyNameRef && element.isBindingDefinition)

    override fun kindOf(element: PsiElement) = when {
        element is GroovyClass -> "class"
        element is GroovyMethod -> "method"
        element is GroovyEnumConstant -> "enum constant"
        element is GroovyVariable && element.isParameter -> "parameter"
        element is GroovyVariable && element.isField -> "field"
        element is GroovyNameRef -> "script binding"
        else -> "variable"
    }
}

/** Structure only (no resolve): declarations, called names, types, annotations and labels. */
class GroovyHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element) {
            is GroovyClass -> holder.color(element.nameIdentifier, GroovyColors.CLASS)
            is GroovyMethod -> holder.color(element.nameIdentifier, GroovyColors.FUNCTION_DECL)
            is GroovyEnumConstant -> holder.color(element.nameIdentifier, GroovyColors.CONSTANT)
            is GroovyVariable -> {
                when {
                    element.isParameter -> holder.color(element.nameIdentifier, GroovyColors.PARAMETER)
                    element.isField -> holder.color(element.nameIdentifier, GroovyColors.FIELD)
                }
            }
            is GroovyType -> if (element.reference != null) holder.color(element.nameElement, GroovyColors.TYPE)
            is GroovyNameRef -> if (element.isCallee) holder.color(element, GroovyColors.FUNCTION_CALL)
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
            G.ANNOTATION -> holder.color(element, GroovyColors.ANNOTATION)
            G.ARGUMENT_LABEL -> {
                val label = element
                    .firstChild
                    ?.takeIf { it.isA(G.IDENTIFIER) }
                holder.color(label, GroovyColors.LABEL)
            }
            G.LABELED_STATEMENT -> holder.color(element.firstChild, GroovyColors.LABEL)
        }
    }
}

class GroovyNamesValidator : LiteNamesValidator(
    GroovyTokens.KEYWORDS.types.map { it.toString() }.toSet(),
)

class GroovyRefactoringSupportProvider : LiteRefactoringSupport(
    local = { it is GroovyVariable && it.useScope is LocalSearchScope },
    member = { it is GroovyNamed || it is GroovyNameRef },
)

class GroovySyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = GroovyLexer()

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when (t) {
            in GroovyTokens.KEYWORDS -> GroovyColors.KEYWORD
            G.SL_COMMENT,
            G.SH_COMMENT -> GroovyColors.LINE_COMMENT
            G.ML_COMMENT -> GroovyColors.BLOCK_COMMENT
            GroovyTokenTypes.mDOC_COMMENT -> GroovyColors.DOC_COMMENT
            in GroovyTokens.STRINGS,
            in GroovyTokens.GSTRING_PARTS,
            GroovyTokenTypes.mREGEX_LITERAL,
            GroovyTokenTypes.mDOLLAR_SLASH_REGEX_LITERAL -> GroovyColors.STRING
            G.T_DOLLAR -> GroovyColors.INTERPOLATION
            in GroovyTokens.NUMBERS -> GroovyColors.NUMBER
            in GroovyTokens.OPERATORS -> GroovyColors.OPERATOR
            G.T_LBRACE,
            G.T_RBRACE -> GroovyColors.BRACES
            G.T_LPAREN,
            G.T_RPAREN -> GroovyColors.PARENS
            G.T_LBRACK,
            G.T_RBRACK -> GroovyColors.BRACKETS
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
