package me.kevinlot.lite.markdown

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import me.kevinlot.lite.core.LiteParser
import me.kevinlot.lite.core.LiteParserDefinition
import me.kevinlot.lite.markdown.MdTokens as T

private val E = MdElementTypes

class MdElementType(
    debugName: String,
) : IElementType(
    debugName,
    MdLanguage,
)

/**
 * Only what navigation and coloring need: headers, fenced code, links, link definitions, code spans, HTML tags,
 * emphasis spans.
 */
class MdParser : LiteParser() {
    private companion object {
        val BLOCK_STARTS = TokenSet.create(
            T.NEWLINE,
            T.HEADER_MARKER,
            T.SETEXT_MARKER,
            T.FENCE_START,
            T.LIST_MARKER,
            T.HR,
        )
    }

    private var wrapping = true

    override fun file() {
        while (!b.eof()) {
            while (at(T.QUOTE_MARKER)) advance()
            when {
                at(T.FENCE_START) -> codeBlock()
                at(T.HEADER_MARKER) -> header()
                at(T.LBRACKET) && la(1) == T.LINK_LABEL -> definition()
                else -> paragraphLine()
            }
            eat(T.NEWLINE)
        }
    }

    private fun codeBlock() {
        val m = mark()
        advance()
        eat(T.FENCE_INFO)
        eat(T.NEWLINE)
        while (at(T.CODE_TEXT) || at(T.QUOTE_MARKER)) advance()
        eat(T.FENCE_END)
        m.done(E.CODE_BLOCK)
    }

    private fun definition() {
        val m = mark()
        advance()
        advance() // label
        eat(T.RBRACKET)
        eat(T.DEF_COLON)
        if (at(T.LINK_DEST)) leaf(E.LINK_DESTINATION)
        while (!lineEnded()) advance()
        m.done(E.LINK_DEFINITION)
    }

    private fun header() {
        val m = mark()
        advance()
        wrapping = false
        inline()
        wrapping = true
        m.done(E.HEADER)
    }

    private fun inline() {
        while (!lineEnded()) {
            when (b.tokenType) {
                T.EMPH -> span(T.EMPH, E.EMPHASIS)
                T.LBRACKET,
                T.IMAGE_START -> link()
                T.STRIKE -> span(T.STRIKE, E.STRIKE)
                T.STRONG -> span(T.STRONG, E.STRONG)
                else -> token()
            }
        }
    }

    private fun lineEnded(): Boolean {
        return b.eof() || at(T.NEWLINE)
    }

    private fun link() {
        val m = mark()
        val image = at(T.IMAGE_START)
        advance()
        val text = mark()
        var depth = 1
        while (!lineEnded() || wraps()) {
            if (at(T.IMAGE_START)) {
                link()
                continue
            }
            if (at(T.LBRACKET)) depth++
            if (at(T.RBRACKET) && --depth == 0) break
            token()
        }
        if (!at(T.RBRACKET)) {
            text.drop()
            m.rollbackTo()
            advance()
            return
        }
        val textEnd = mark()
        advance()
        when {
            at(T.LPAREN) -> {
                textEnd.drop()
                text.drop()
                advance()
                if (at(T.LINK_DEST)) leaf(E.LINK_DESTINATION)
                while (!lineEnded() && !at(T.RPAREN)) advance()
                eat(T.RPAREN)
                m.done(E.LINK)
            }
            at(T.LBRACKET) && b.rawLookup(-1) == T.RBRACKET -> {
                textEnd.drop()
                text.drop()
                advance()
                val label = mark()
                while (!lineEnded() && !at(T.RBRACKET)) advance()
                label.done(E.LINK_LABEL_REF)
                eat(T.RBRACKET)
                m.done(E.LINK)
            }
            !image && depth == 0 -> {
                // shortcut reference `[label]`: the text is the label
                textEnd.rollbackTo()
                text.done(E.LINK_LABEL_REF)
                advance()
                m.done(E.LINK)
            }
            else -> {
                textEnd.drop()
                text.drop()
                m.done(E.LINK)
            }
        }
    }

    /** A line of text, and the header it is when a `===` or `---` line underlines it. */
    private fun paragraphLine() {
        if (lineEnded()) return
        val m = mark()
        inline()
        if (!(at(T.NEWLINE) && la(1) == T.SETEXT_MARKER)) return m.drop()
        advance()
        advance()
        m.done(E.HEADER)
    }

    /** `**…**`, `*…*`, `~~…~~` on one line; a lone marker stays a marker. */
    private fun span(
        marker: IElementType,
        type: IElementType,
    ) {
        val m = mark()
        advance()
        while (!lineEnded() && !at(marker)) {
            when (b.tokenType) {
                T.LBRACKET,
                T.IMAGE_START -> link()
                else -> token()
            }
        }
        if (!at(marker)) {
            m.rollbackTo()
            advance()
            return
        }
        advance()
        m.done(type)
    }

    /** One token, as an element of its own when it holds references. */
    private fun token() {
        when (b.tokenType) {
            T.CODE_SPAN -> leaf(E.CODE_SPAN)
            T.HTML -> leaf(E.HTML_TAG)
            else -> advance()
        }
    }

    /** A link text may wrap inside its paragraph: not over a blank line, nor into another block. */
    private fun wraps(): Boolean {
        if (!wrapping || !at(T.NEWLINE)) return false
        val quoted = la(1) == T.QUOTE_MARKER
        val first = if (quoted) 2 else 1
        val next = la(first) ?: return false
        return next !in BLOCK_STARTS && !(next == T.LBRACKET && la(first + 1) == T.LINK_LABEL)
    }
}

class MdParserDefinition : LiteParserDefinition(
    comments = T.COMMENTS,
    element = MdPsiFactoryImpl::create,
    file = ::MdFile,
    fileNode = E.FILE,
    lexer = ::MdLexer,
    parser = ::MdParser,
    whitespaces = T.WHITESPACES,
)

object MdElementTypes {
    val FILE = IFileElementType("LITE_MARKDOWN_FILE", MdLanguage)

    val HEADER = t("HEADER")
    val CODE_BLOCK = t("CODE_BLOCK")
    val CODE_SPAN = t("CODE_SPAN_ELEMENT")
    val HTML_TAG = t("HTML_TAG")
    val LINK = t("LINK") // [text](dest), ![alt](src), [text][label], [label]
    val LINK_DESTINATION = t("LINK_DESTINATION")
    val LINK_LABEL_REF = t("LINK_LABEL_REF")
    val LINK_DEFINITION = t("LINK_DEFINITION")
    val EMPHASIS = t("EMPHASIS")
    val STRONG = t("STRONG")
    val STRIKE = t("STRIKE")

    private fun t(name: String): MdElementType {
        return MdElementType(name)
    }
}
