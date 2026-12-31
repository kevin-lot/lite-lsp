package me.kevinlot.lite.markdown

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.MarkdownFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser

/** A Markdown text and its tree, as the preview shows them. */
internal class MdBounded(
    val text: String,
    val tree: ASTNode,
)

/**
 * The limits of the preview; the editor keeps the full text. Swing lays out a block in quadratic time, on the UI
 * thread. The parser also calls itself for each level of lists and quotes.
 */
internal object MdBounds {
    const val CUT = " …"

    /**
     * The characters of a line or a paragraph: 20 000 links (140 KB) took 5 s of layout, 1 400 links (10 KB) less than
     * 0.3 s.
     */
    const val MAX_BLOCK = 10_000

    /** The characters of quote markers, list markers and indentation at the start of a line: about 100 levels. */
    const val MAX_PREFIX = 200

    /**
     * [text] with each line and each paragraph cut at [MAX_BLOCK] characters and each prefix at [MAX_PREFIX], parsed.
     */
    fun parse(
        text: String,
        flavour: MarkdownFlavourDescriptor,
    ): MdBounded {
        val lines = text
            .split('\n')
            .joinToString("\n") { line(it) }
        val tree = tree(lines, flavour)
        val long = paragraphs(tree).filter { it.endOffset - it.startOffset > MAX_BLOCK }
        if (long.isEmpty()) return MdBounded(lines, tree)
        val cut = StringBuilder(lines.length)
        var from = 0
        for (paragraph in long) {
            val paragraphText = lines.substring(
                paragraph.startOffset,
                paragraph.endOffset,
            )
            val shortened = cut(paragraphText)
            cut
                .append(lines, from, paragraph.startOffset)
                .append(shortened)
            from = paragraph.endOffset
        }
        cut.append(lines, from, lines.length)
        val bounded = cut.toString()
        val boundedTree = tree(bounded, flavour)
        return MdBounded(bounded, boundedTree)
    }

    /** [text], or its first [MAX_BLOCK] characters and a mark. */
    private fun cut(text: String): String {
        if (text.length <= MAX_BLOCK) return text
        var end = MAX_BLOCK
        if (text[end - 1].isHighSurrogate()) end--
        return text.substring(0, end) + CUT
    }

    /** [line] with its prefix cut at [MAX_PREFIX] characters: deeper levels show at the last one kept. */
    private fun line(line: String): String {
        val prefix = prefixLength(line)
        if (prefix <= MAX_PREFIX) return cut(line)
        val kept = line.substring(0, MAX_PREFIX) + line.substring(prefix)
        return cut(kept)
    }

    /** The length of a list marker at [start] of [line] that a space or a tab follows, else 0. */
    private fun markerLength(
        line: String,
        start: Int,
    ): Int {
        var end = start
        while (end < line.length && end - start < 9 && line[end].isDigit()) end++
        val ordered = end > start && end < line.length && (line[end] == '.' || line[end] == ')')
        val bullet = end == start && line[start] in "-*+"
        if (!ordered && !bullet) return 0
        val after = end + 1
        if (after < line.length && line[after] != ' ' && line[after] != '\t') return 0
        return after - start
    }

    /** The paragraphs of [tree], outer first; a loop, not a call for each level of the tree. */
    private fun paragraphs(tree: ASTNode): List<ASTNode> {
        val found = ArrayList<ASTNode>()
        val pending = ArrayDeque(listOf(tree))
        while (pending.isNotEmpty()) {
            val node = pending.removeFirst()
            if (node.type == MarkdownElementTypes.PARAGRAPH) {
                found += node
                continue
            }
            pending.addAll(0, node.children)
        }
        return found.sortedBy { it.startOffset }
    }

    /**
     * The length of the spaces, tabs, `>` and list markers (`-`, `*`, `+`, `1.`, `1)` before a space) that start
     * [line].
     */
    private fun prefixLength(line: String): Int {
        var i = 0
        while (i < line.length) {
            val marker = markerLength(line, i)
            if (line[i] != ' ' && line[i] != '\t' && line[i] != '>' && marker == 0) return i
            i += maxOf(marker, 1)
        }
        return i
    }

    private fun tree(
        text: CharSequence,
        flavour: MarkdownFlavourDescriptor,
    ): ASTNode {
        return MarkdownParser(
            flavour,
            true,
            CancellationToken.NonCancellable,
        ).buildMarkdownTreeFromString(text)
    }
}
