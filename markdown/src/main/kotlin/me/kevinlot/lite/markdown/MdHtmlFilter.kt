package me.kevinlot.lite.markdown

import com.intellij.openapi.util.text.StringUtil
import java.net.URI
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.Outcome
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator

/**
 * The raw HTML of a Markdown file, kept to what GitHub shows: allowed tags and attributes, nothing that loads, runs or
 * embeds. Swing would fetch remote images and frames on the UI thread, and create the class an `<object>` names.
 */
internal object MdHtmlFilter {
    private val ATTRIBUTE = Regex("""([a-zA-Z_:][-\w:.]*+)(?:\s*+=\s*+(?:"([^"]*+)"|'([^']*+)'|([^\s"'=<>`]++)))?""")
    private val ATTRIBUTES = setOf(
        "align",
        "alt",
        "colspan",
        "height",
        "href",
        "name",
        "rowspan",
        "src",
        "title",
        "valign",
        "width",
    )

    /**
     * Tags whose content is no text to show: dropped with it; without its end tag, up to the end, as a browser does.
     */
    private val HIDDEN = Regex(
        """<(applet|embed|frameset|iframe|noembed|noframes|object|script|select|style|template|textarea|title|xmp)\b[\s\S]*?(?:</\1\s*>|\z)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A comment (up to the end when it is not closed), or a tag (group 1: `/` of a closing tag, group 2: the name,
     * group 3: the attributes). No `<` inside a tag, so a tag that does not end stops at the next `<`: linear time.
     */
    private val PIECE = Regex("""<!--[\s\S]*?(?:-->|\z)|<(/?)([a-zA-Z][a-zA-Z0-9]*+)((?:[^<>"']++|"[^<"]*+"|'[^<']*+')*+)>""")
    private val SCHEMES = setOf("file", "http", "https", "mailto")
    private val TAGS = setOf(
        "a",
        "abbr",
        "b",
        "blockquote",
        "br",
        "caption",
        "center",
        "code",
        "dd",
        "del",
        "details",
        "div",
        "dl",
        "dt",
        "em",
        "h1",
        "h2",
        "h3",
        "h4",
        "h5",
        "h6",
        "hr",
        "i",
        "img",
        "ins",
        "kbd",
        "li",
        "ol",
        "p",
        "pre",
        "q",
        "s",
        "samp",
        "small",
        "span",
        "strike",
        "strong",
        "sub",
        "summary",
        "sup",
        "table",
        "tbody",
        "td",
        "tfoot",
        "th",
        "thead",
        "tr",
        "tt",
        "u",
        "ul",
        "var",
    )

    /**
     * [html] with only the allowed tags and attributes; relative addresses resolve against [base], as Markdown links
     * do.
     */
    fun clean(
        html: String,
        base: URI?,
    ): String {
        val text = html.replace(HIDDEN, "")
        val out = StringBuilder()
        var at = 0
        for (piece in PIECE.findAll(text)) {
            out
                .append(escape(
                    text.substring(at, piece.range.first),
                ))
                .append(tag(piece, base))
            at = piece.range.last + 1
        }
        return out
            .append(escape(text.substring(at)))
            .toString()
    }

    /** The providers of the raw HTML nodes of `intellij-markdown`, which copies them as they are. */
    fun providers(base: URI?): Map<IElementType, GeneratingProvider> {
        val provider = Provider(base)
        return mapOf(
            MarkdownElementTypes.HTML_BLOCK to provider,
            MarkdownTokenTypes.HTML_TAG to provider,
        )
    }

    /** An anchor, a relative address (made absolute), or an address of an allowed scheme; else none. */
    private fun address(
        value: String,
        base: URI?,
    ): String? {
        val trimmed = value.trim()
        if (trimmed.startsWith("#")) return trimmed
        val uri = when (val parsed = LiteText.uri(trimmed)) {
            is Outcome.Err -> return null
            is Outcome.Ok -> parsed.value
        }
        val scheme = uri
            .scheme
            ?.lowercase()
        if (scheme != null) return trimmed.takeIf { scheme in SCHEMES }
        // `//host/…` names another machine: no file to resolve it against
        if (uri.rawAuthority != null) return null
        return base
            ?.resolve(uri)
            ?.toString()
            ?: trimmed
    }

    private fun attribute(
        match: MatchResult,
        base: URI?,
    ): String? {
        val name = match
            .groupValues[1]
            .lowercase()
        if (name !in ATTRIBUTES) return null
        val raw = match
            .groupValues[2]
            .ifEmpty { match.groupValues[3] }
            .ifEmpty { match.groupValues[4] }
        val value = StringUtil.unescapeXmlEntities(raw)
        val kept = when (name) {
            "href",
            "src" -> address(value, base) ?: return null
            else -> value
        }
        return " $name=\"${StringUtil.escapeXmlEntities(kept)}\""
    }

    /** Text between tags keeps its entities; a lone `<` or `>` is text, not markup. */
    private fun escape(text: String): String {
        return text
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun tag(
        piece: MatchResult,
        base: URI?,
    ): String {
        if (piece.value.startsWith("<!--")) return ""
        val name = piece
            .groupValues[2]
            .lowercase()
        if (name !in TAGS) return ""
        if (piece.groupValues[1] == "/") return "</$name>"
        val attributes = ATTRIBUTE
            .findAll(piece.groupValues[3])
            .mapNotNull { attribute(it, base) }
            .joinToString("")
        return "<$name$attributes>"
    }

    private class Provider(
        private val base: URI?,
    ) : GeneratingProvider {
        override fun processNode(
            visitor: HtmlGenerator.HtmlGeneratingVisitor,
            text: String,
            node: ASTNode,
        ) {
            visitor.consumeHtml(clean(
                node.getTextInNode(text).toString(),
                base,
            ))
        }
    }
}
