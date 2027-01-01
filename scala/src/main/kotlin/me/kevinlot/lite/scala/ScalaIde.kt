package me.kevinlot.lite.scala

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.psi.PsiElement
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteCStyleCommenter
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteNamesValidator
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.core.isA
import me.kevinlot.lite.scala.ScalaElementTypes as E
import me.kevinlot.lite.scala.ScalaTokens as T

class ScalaBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACE, T.RBRACE, true),
    BracePair(T.LPAREN, T.RPAREN, false),
    BracePair(T.LBRACKET, T.RBRACKET, false),
)

class ScalaCommenter : LiteCStyleCommenter()

class ScalaFindUsagesProvider : LiteFindUsagesProvider(
    ::ScalaLexer,
    TokenSet.create(T.IDENT),
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is ScalaNamed
    }

    override fun kindOf(element: PsiElement): String {
        return when {
            element is ScalaClass && element.isObject -> "object"
            element is ScalaClass && element.isTrait -> "trait"
            element is ScalaClass && element.isEnum -> "enum"
            element is ScalaClass -> "class"
            element is ScalaEnumCase -> "enum case"
            element is ScalaFunction -> "method"
            element is ScalaGiven -> "given"
            element is ScalaTypeAlias -> "type"
            element is ScalaTypeParam -> "type parameter"
            element is ScalaVariable && element.isParam -> "parameter"
            element is ScalaVariable && element.isMember -> "field"
            else -> "variable"
        }
    }
}

/**
 * Structure only (no resolve): declarations, called names, types, annotations and the Scala 3 keywords the lexer reads
 * as names.
 */
class ScalaHighlightingAnnotator : Annotator {
    private companion object {
        val PATH_OWNERS = listOf(E.IMPORT_EXPR, E.MEMBER)
    }

    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element) {
            is ScalaClass -> holder.color(
                element.nameIdentifier,
                ScalaColors.CLASS,
            )
            is ScalaEnumCase -> holder.color(
                element.nameIdentifier,
                ScalaColors.CONSTANT,
            )
            is ScalaFunction -> holder.color(
                element.nameIdentifier,
                ScalaColors.FUNCTION_DECL,
            )
            is ScalaMember -> colorMember(element, holder)
            is ScalaNamedArg -> holder.color(
                element.nameElement,
                ScalaColors.PARAMETER,
            )
            is ScalaRef -> if (element.isCallee) holder.color(element, ScalaColors.FUNCTION_CALL)
            is ScalaType -> {
                val color = if (element.parent.isA(E.ANNOTATION)) ScalaColors.ANNOTATION else ScalaColors.TYPE
                holder.color(element.nameElement, color)
            }
            is ScalaTypeAlias,
            is ScalaTypeParam -> holder.color(element.nameIdentifier, ScalaColors.TYPE)
            is ScalaVariable -> colorVariable(element, holder)
            else -> colorToken(element, holder)
        }
    }

    private fun colorMember(
        member: ScalaMember,
        holder: AnnotationHolder,
    ) {
        if (PATH_OWNERS.any { member.parent.isA(it) } || member.isThis) return
        val color = if (member.isCallee) ScalaColors.FUNCTION_CALL else ScalaColors.FIELD
        holder.color(member.nameElement, color)
    }

    private fun colorToken(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when {
            element.isA(T.SOFT_KEYWORD) -> holder.color(element, ScalaColors.KEYWORD)
            element.isA(T.AT) && element.parent.isA(E.ANNOTATION) -> holder.color(element, ScalaColors.ANNOTATION)
        }
    }

    private fun colorVariable(
        variable: ScalaVariable,
        holder: AnnotationHolder,
    ) {
        when {
            variable.isParam -> holder.color(
                variable.nameIdentifier,
                ScalaColors.PARAMETER,
            )
            variable.isMember -> holder.color(
                variable.nameIdentifier,
                ScalaColors.FIELD,
            )
        }
    }
}

class ScalaNamesValidator : LiteNamesValidator(
    T.KEYWORDS.keys,
) {
    private companion object {
        val ESCAPED = Regex("`[^`\n\r]+`")
    }

    override fun isEscapedName(name: String): Boolean {
        return ESCAPED.matches(name)
    }
}

class ScalaRefactoringSupportProvider : LiteRefactoringSupport(
    hierarchy = ScalaInheritance,
    local = { it is ScalaVariable && it.useScope is LocalSearchScope },
    member = { it is ScalaNamed },
)

/** A class and its companion object share their name: renaming one renames the other. */
class ScalaRenameProcessor : RenamePsiElementProcessor() {
    override fun canProcessElement(element: PsiElement): Boolean {
        return element is ScalaClass
    }

    override fun prepareRenaming(
        element: PsiElement,
        newName: String,
        allRenames: MutableMap<PsiElement, String>,
        scope: SearchScope,
    ) {
        (element as? ScalaClass)
            ?.companion
            ?.let { allRenames[it] = newName }
    }
}

class ScalaSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return ScalaLexer()
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when (t) {
            in T.KEYWORD_SET -> ScalaColors.KEYWORD
            T.LINE_COMMENT,
            T.SHEBANG -> ScalaColors.LINE_COMMENT
            T.BLOCK_COMMENT -> ScalaColors.BLOCK_COMMENT
            T.DOC_COMMENT -> ScalaColors.DOC_COMMENT
            T.STRING,
            T.CHAR,
            T.SYMBOL,
            T.ISTRING_BEGIN,
            T.ISTRING_TEXT,
            T.ISTRING_END -> ScalaColors.STRING
            T.DOLLAR,
            T.INTERPOLATOR -> ScalaColors.INTERPOLATION
            T.NUMBER -> ScalaColors.NUMBER
            in T.OPERATORS -> ScalaColors.OPERATOR
            T.LBRACE,
            T.RBRACE -> ScalaColors.BRACES
            T.LPAREN,
            T.RPAREN -> ScalaColors.PARENS
            T.LBRACKET,
            T.RBRACKET -> ScalaColors.BRACKETS
            else -> null
        }
        return pack(key)
    }
}

class ScalaSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::ScalaSyntaxHighlighter,
)

object ScalaColors : LiteColors(
    "SCALA",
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
}
