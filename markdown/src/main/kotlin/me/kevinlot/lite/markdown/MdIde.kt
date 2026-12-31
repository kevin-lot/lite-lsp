package me.kevinlot.lite.markdown

import com.intellij.lang.BracePair
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.refactoring.NamesValidator
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as C
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.EffectType
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import java.awt.Color
import java.awt.Font
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LiteBraceMatcher
import me.kevinlot.lite.core.LiteColors
import me.kevinlot.lite.core.LiteCommenter
import me.kevinlot.lite.core.LiteFindUsagesProvider
import me.kevinlot.lite.core.LiteHighlighterFactory
import me.kevinlot.lite.core.LiteRefactoringSupport
import me.kevinlot.lite.core.color
import me.kevinlot.lite.markdown.MdElementTypes as E
import me.kevinlot.lite.markdown.MdTokens as T

class MdBraceMatcher : LiteBraceMatcher(
    BracePair(T.LBRACKET, T.RBRACKET, false),
    BracePair(T.LPAREN, T.RPAREN, false),
)

class MdCommenter : LiteCommenter(
    null,
    BlockComment("<!--", "-->"),
)

class MdFindUsagesProvider : LiteFindUsagesProvider(
    ::MdLexer,
    TokenSet.create(
        T.TEXT,
        T.LINK_DEST,
        T.LINK_LABEL,
        T.CODE_SPAN,
        T.HTML,
    ),
    T.COMMENTS,
    TokenSet.EMPTY,
) {
    override fun isDeclaration(element: PsiElement): Boolean {
        return element is MdHeader || element is MdLinkDefinition
    }

    override fun kindOf(element: PsiElement): String {
        return if (element is MdHeader) "header" else "link definition"
    }
}

/** Headers in bold header color, emphasis in italic/bold/struck, link texts. */
class MdHighlightingAnnotator : Annotator {
    private companion object {
        val BOLD = TextAttributes(null, null, null, null, Font.BOLD)
        val ITALIC = TextAttributes(null, null, null, null, Font.ITALIC)
        val LINK_TEXTS = TokenSet.create(T.TEXT)
        val STRUCK = TextAttributes(
            null,
            null,
            Color.GRAY,
            EffectType.STRIKEOUT,
            Font.PLAIN,
        )
    }

    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        when (element.node.elementType) {
            E.EMPHASIS -> style(holder, element, ITALIC)
            E.HEADER -> {
                holder.color(element, MdColors.HEADER)
                style(holder, element, BOLD)
            }
            E.LINK -> element.node.getChildren(LINK_TEXTS).forEach { holder.color(it.psi, MdColors.LINK_TEXT) }
            E.STRIKE -> style(holder, element, STRUCK)
            E.STRONG -> style(holder, element, BOLD)
        }
    }

    private fun style(
        holder: AnnotationHolder,
        element: PsiElement,
        attributes: TextAttributes,
    ) {
        holder
            .newSilentAnnotation(HighlightSeverity.INFORMATION)
            .range(element)
            .enforcedTextAttributes(attributes)
            .create()
    }
}

/** A header or a label: any one-line text. */
class MdNamesValidator : NamesValidator {
    override fun isIdentifier(
        name: String,
        project: Project?,
    ): Boolean {
        return name.isNotBlank() && '\n' !in name
    }

    override fun isKeyword(
        name: String,
        project: Project?,
    ): Boolean {
        return false
    }
}

class MdRefactoringSupportProvider : LiteRefactoringSupport(
    member = { it is MdHeader || it is MdLinkDefinition },
)

class MdSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer {
        return MdLexer()
    }

    override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
        val key = when (t) {
            T.CODE_SPAN,
            T.CODE_TEXT -> MdColors.CODE
            T.FENCE_START,
            T.FENCE_END,
            T.FENCE_INFO -> MdColors.FENCE
            T.FRONT_MATTER -> MdColors.FRONT_MATTER
            T.HEADER_MARKER,
            T.SETEXT_MARKER -> MdColors.HEADER
            T.HTML -> MdColors.HTML
            T.HTML_COMMENT -> MdColors.COMMENT
            T.LINK_DEST,
            T.AUTOLINK,
            T.URL -> MdColors.LINK_DEST
            T.LINK_LABEL -> MdColors.LABEL
            T.QUOTE_MARKER,
            T.LIST_MARKER,
            T.CHECKBOX,
            T.HR,
            T.EMPH,
            T.STRONG,
            T.STRIKE,
            T.PIPE -> MdColors.MARKER
            else -> null
        }
        return pack(key)
    }
}

class MdSyntaxHighlighterFactory : LiteHighlighterFactory(
    ::MdSyntaxHighlighter,
)

object MdColors : LiteColors(
    "MD",
) {
    val HEADER = key("HEADER", C.KEYWORD)
    val MARKER = key("MARKER", C.OPERATION_SIGN)
    val CODE = key("CODE", C.STRING)
    val FENCE = key("FENCE", C.BLOCK_COMMENT)
    val LINK_TEXT = key("LINK_TEXT", C.FUNCTION_CALL)
    val LINK_DEST = key("LINK_DEST", C.HIGHLIGHTED_REFERENCE)
    val LABEL = key("LABEL", C.LABEL)
    val HTML = key("HTML", C.MARKUP_TAG)
    val COMMENT = key("COMMENT", C.BLOCK_COMMENT)
    val FRONT_MATTER = key("FRONT_MATTER", C.DOC_COMMENT)
}
