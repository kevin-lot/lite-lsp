package me.kevinlot.lite.groovy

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
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.color
import me.kevinlot.lite.groovy.upstream.lexer.GroovyLexer
import me.kevinlot.lite.groovy.upstream.lexer.GroovyTokenTypes
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes as G

class GroovyBraceMatcher :
    LiteBraceMatcher(Triple(G.T_LBRACE, G.T_RBRACE, true), Triple(G.T_LPAREN, G.T_RPAREN, false), Triple(G.T_LBRACK, G.T_RBRACK, false))

class GroovyCommenter : LiteCStyleCommenter()

class GroovyFindUsagesProvider :
    LiteFindUsagesProvider(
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
                holder.color(
                    element.nameElement,
                    when {
                        element.isCallee -> GroovyColors.FUNCTION_CALL
                        else -> GroovyColors.FIELD
                    },
                )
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
            G.ARGUMENT_LABEL -> holder.color(element.firstChild?.takeIf { it.node.elementType == G.IDENTIFIER }, GroovyColors.LABEL)
            G.LABELED_STATEMENT -> holder.color(element.firstChild, GroovyColors.LABEL)
        }
    }
}

class GroovyNamesValidator : LiteNamesValidator(GroovyTokens.KEYWORDS.types.map { it.toString() }.toSet())

class GroovyRefactoringSupportProvider : RefactoringSupportProvider() {
    override fun isInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ) = element is GroovyVariable && element.useScope is LocalSearchScope

    override fun isMemberInplaceRenameAvailable(
        element: PsiElement,
        context: PsiElement?,
    ) = element is GroovyNamed || element is GroovyNameRef
}

class GroovySyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = GroovyLexer()

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        return pack(
            when (t) {
                in GroovyTokens.KEYWORDS -> GroovyColors.KEYWORD
                G.SL_COMMENT, G.SH_COMMENT -> GroovyColors.LINE_COMMENT
                G.ML_COMMENT -> GroovyColors.BLOCK_COMMENT
                GroovyTokenTypes.mDOC_COMMENT -> GroovyColors.DOC_COMMENT
                in GroovyTokens.STRINGS, in GroovyTokens
                    .GSTRING_PARTS, GroovyTokenTypes.mREGEX_LITERAL, GroovyTokenTypes.mDOLLAR_SLASH_REGEX_LITERAL,
                -> GroovyColors.STRING
                G.T_DOLLAR -> GroovyColors.INTERPOLATION
                in GroovyTokens.NUMBERS -> GroovyColors.NUMBER
                in GroovyTokens.OPERATORS -> GroovyColors.OPERATOR
                G.T_LBRACE, G.T_RBRACE -> GroovyColors.BRACES
                G.T_LPAREN, G.T_RPAREN -> GroovyColors.PARENS
                G.T_LBRACK, G.T_RBRACK -> GroovyColors.BRACKETS
                else -> null
            },
        )
    }
}

class GroovySyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter = GroovySyntaxHighlighter()
}

object GroovyColors {
    val KEYWORD = key("GROOVY_KEYWORD", C.KEYWORD)
    val LINE_COMMENT = key("GROOVY_LINE_COMMENT", C.LINE_COMMENT)
    val BLOCK_COMMENT = key("GROOVY_BLOCK_COMMENT", C.BLOCK_COMMENT)
    val DOC_COMMENT = key("GROOVY_DOC_COMMENT", C.DOC_COMMENT)
    val STRING = key("GROOVY_STRING", C.STRING)
    val INTERPOLATION = key("GROOVY_INTERPOLATION", C.VALID_STRING_ESCAPE)
    val NUMBER = key("GROOVY_NUMBER", C.NUMBER)
    val OPERATOR = key("GROOVY_OPERATOR", C.OPERATION_SIGN)
    val BRACES = key("GROOVY_BRACES", C.BRACES)
    val PARENS = key("GROOVY_PARENS", C.PARENTHESES)
    val BRACKETS = key("GROOVY_BRACKETS", C.BRACKETS)
    val ANNOTATION = key("GROOVY_ANNOTATION", C.METADATA)
    val CLASS = key("GROOVY_CLASS", C.CLASS_NAME)
    val TYPE = key("GROOVY_TYPE", C.CLASS_REFERENCE)
    val FUNCTION_DECL = key("GROOVY_FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val FUNCTION_CALL = key("GROOVY_FUNCTION_CALL", C.FUNCTION_CALL)
    val PARAMETER = key("GROOVY_PARAMETER", C.PARAMETER)
    val FIELD = key("GROOVY_FIELD", C.INSTANCE_FIELD)
    val CONSTANT = key("GROOVY_CONSTANT", C.CONSTANT)
    val LABEL = key("GROOVY_LABEL", C.LABEL)

    private fun key(
        n: String,
        f: TextAttributesKey,
    ) = createTextAttributesKey(n, f)
}
