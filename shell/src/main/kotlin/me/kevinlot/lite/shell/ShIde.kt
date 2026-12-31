package me.kevinlot.lite.shell

import com.intellij.codeInsight.TargetElementEvaluatorEx2
import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.refactoring.NamesValidator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteCommenter
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.shell.ShTokens as T

class ShBraceMatcher : LiteBraceMatcher(
    BracePair(
        T.ARITHMETIC_OPEN,
        T.ARITHMETIC_CLOSE,
        false,
    ),
    BracePair(T.LEFT_CURLY, T.RIGHT_CURLY, true),
    BracePair(T.LEFT_PAREN, T.RIGHT_PAREN, false),
    BracePair(
        T.LEFT_DOUBLE_BRACKET,
        T.RIGHT_DOUBLE_BRACKET,
        false,
    ),
    BracePair(T.LEFT_SQUARE, T.RIGHT_SQUARE, false),
    BracePair(
        T.ARITH_SQUARE_LEFT,
        T.ARITH_SQUARE_RIGHT,
        false,
    ),
    BracePair(
        T.OPEN_BACKQUOTE,
        T.CLOSE_BACKQUOTE,
        false,
    ),
)

class ShCommenter : LiteCommenter(
    "#",
    null,
)

class ShFindUsagesProvider : LiteFindUsagesProvider(
    ::ShLexer,
    T.NAMES,
    T.COMMENTS,
    T.STRINGS,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return ShPsi.isDeclaration(element)
    }

    override fun kindOf(element: PsiElement): String {
        return when (element) {
            is ShFunction -> "function"
            else -> "variable"
        }
    }
}

/** Function definitions, command names, assigned variables and the expansions of a heredoc (no resolve). */
class ShHighlightingAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element) {
            is ShFunction -> holder.color(
                element.nameIdentifier,
                ShColors.FUNCTION_DECL,
            )
            is ShLiteral -> {
                val command = element.commandToken
                val color = if (command != null) ShColors.COMMAND else ShColors.ASSIGNED
                holder.color(command ?: element.nameIdentifier, color)
            }
            is ShVarDecl -> holder.color(
                element.nameIdentifier,
                ShColors.ASSIGNED,
            )
            // the lexer makes one token of a heredoc's body: its expansions are colored over it
            is ShHeredoc -> element.expansions().forEach { holder.color(it, ShColors.VARIABLE) }
        }
    }
}

/** Variables: `[A-Za-z_][A-Za-z0-9_]*`; function names may also hold `-`, `.` and `:`. */
class ShNamesValidator : NamesValidator {
    private companion object {
        val NAME = Regex("[A-Za-z_][A-Za-z0-9_:.-]*")
        val KEYWORDS = setOf(
            "if",
            "then",
            "else",
            "elif",
            "fi",
            "for",
            "in",
            "while",
            "until",
            "do",
            "done",
            "case",
            "esac",
            "function",
            "select",
            "time",
            "coproc",
        )
    }

    override fun isIdentifier(
        name: String,
        project: Project?,
    ): Boolean {
        return NAME.matches(name) && name !in KEYWORDS
    }

    override fun isKeyword(
        name: String,
        project: Project?,
    ): Boolean {
        return name in KEYWORDS
    }
}

class ShRefactoringSupportProvider : LiteRefactoringSupport(
    local = { it is ShVarDecl && it.isDeclaration && it.useScope is LocalSearchScope },
    member = { ShPsi.isDeclaration(it) },
)

class ShSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return ShLexer()
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when (t) {
            in T.KEYWORD_SET -> ShColors.KEYWORD
            in T.COMMENTS -> ShColors.COMMENT
            T.CLOSE_QUOTE,
            T.OPEN_QUOTE,
            T.RAW_STRING,
            T.STRING_CONTENT -> ShColors.STRING
            T.HEREDOC_CONTENT,
            T.HEREDOC_RAW -> ShColors.HEREDOC
            T.HEREDOC_MARKER_END,
            T.HEREDOC_MARKER_START,
            T.HEREDOC_MARKER_TAG -> ShColors.HEREDOC_MARKER
            T.NUMBER -> ShColors.NUMBER
            T.VAR -> ShColors.VARIABLE
            T.ARITH_SQUARE_LEFT,
            T.ARITH_SQUARE_RIGHT,
            T.CLOSE_BACKQUOTE,
            T.DOLLAR,
            T.OPEN_BACKQUOTE,
            T.PARAM_SEPARATOR -> ShColors.EXPANSION
            T.REDIRECT -> ShColors.REDIRECT
            T.CASE_END,
            T.CONNECTOR,
            T.SEPARATOR -> ShColors.OPERATOR
            else -> null
        }
        return pack(key)
    }
}

class ShSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::ShSyntaxHighlighter,
)

/**
 * The declaration under the caret, for rename and Find Usages: a word is a [ShLiteral] node, which declares only for
 * some commands (`local x`), so the nearest named element is not always the declaration (`x` of `x=1`).
 */
class ShTargetElementEvaluator : TargetElementEvaluatorEx2() {
    override fun getNamedElement(element: PsiElement): PsiElement? {
        val declaration = generateSequence(element.parent) { it.parent }
            .takeWhile { it !is PsiFile }
            .filterIsInstance<PsiNameIdentifierOwner>()
            .firstOrNull(ShPsi::isDeclaration)
            ?: return null
        return declaration.takeIf { it.nameIdentifier === element }
    }

    override fun isAcceptableNamedParent(parent: PsiElement): Boolean {
        return parent !is ShVarDecl || parent.isDeclaration
    }
}

object ShColors : LiteColors(
    "SH",
) {
    val KEYWORD = key("KEYWORD", C.KEYWORD)
    val COMMENT = key("COMMENT", C.LINE_COMMENT)
    val STRING = key("STRING", C.STRING)
    val HEREDOC = key("HEREDOC", C.STRING)
    val HEREDOC_MARKER = key("HEREDOC_MARKER", C.LABEL)
    val NUMBER = key("NUMBER", C.NUMBER)
    val VARIABLE = key("VARIABLE", C.INSTANCE_FIELD)
    val EXPANSION = key("EXPANSION", C.BRACES)
    val OPERATOR = key("OPERATOR", C.OPERATION_SIGN)
    val REDIRECT = key("REDIRECT", C.OPERATION_SIGN)
    val FUNCTION_DECL = key("FUNCTION_DECL", C.FUNCTION_DECLARATION)
    val COMMAND = key("COMMAND", C.FUNCTION_CALL)
    val ASSIGNED = key("ASSIGNED", C.INSTANCE_FIELD)
}
