package me.kevinlot.lite.typescript.angular

import com.intellij.openapi.util.TextRange
import com.intellij.psi.tree.IElementType
import me.kevinlot.lite.core.EmbeddedCode
import me.kevinlot.lite.core.TextSpan

object AngularSyntax {
    private val ALIAS = Regex("""^\s*as\s+([A-Za-z_$][\w$]*)\s*$""")

    private val BINDING = Regex("""([\[(][^\s=<>"'`]+[\])])\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val FOR_ITEM = Regex("""^(\s*)([A-Za-z_$][\w$]*)(\s+of\s+)(?=\S)""")

    // `(click)="delete.emit()"`, `{{ class }}`: a member may be named like a keyword, which TypeScript only reads after
    // `this.`
    private val KEYWORD_MEMBER = Regex(
        """^\s*(?:break|case|catch|class|continue|default|delete|do|export|import|return|switch|throw|try|var|while|with)\s*(?:[.(]|$)""",
    )

    private val WHEN = Regex("""^\s*(?:(?:hydrate|prefetch)\s+)?when\s+(?=\S)""")
    private val TRACK = Regex("""^\s*track\s+(?=\S)""")
    private val VARIABLES = Regex("""^\s*let\s+\S""")
    val KEYWORD = Regex("""@(?:case|default|defer|else(?:\s+if)?|empty|error|for|if|let|loading|placeholder|switch)(?![\w-])""")
    private val WITH_HEADER = setOf(AngularTokens.HEADER, AngularTokens.LOOP)

    /** The fragment of an attribute value: all of it, for a binding. */
    fun attribute(
        name: String,
        text: String,
        value: TextRange,
    ): List<EmbeddedCode> {
        return when {
            value.isEmpty -> emptyList()
            name.startsWith("[") -> listOfNotNull(expression(text, value))
            name.startsWith("(") -> {
                val self = "this."
                    .takeIf { KEYWORD_MEMBER.containsMatchIn(value.substring(text)) }
                    .orEmpty()
                listOf(EmbeddedCode.of(
                    value,
                    prefix = self,
                    suffix = "\n",
                ))
            }
            else -> emptyList()
        }
    }

    /** The offset of the [close] that ends what starts at [from], outside strings and brackets. */
    fun closing(
        text: String,
        from: Int,
        close: Char,
    ): Int? {
        var found: Int? = null
        scan(
            text,
            TextRange(from, text.length),
        ) { at, c -> if (c == close && found == null) found = at }
        return found
    }

    /** [range] as one expression in parentheses, its pipes written as calls, then [suffix]; null when it is blank. */
    fun expression(
        text: String,
        range: TextRange,
        suffix: String = ");\n",
    ): EmbeddedCode? {
        val source = range
            .substring(text)
            .ifBlank { return null }
        val self = "this."
            .takeIf { KEYWORD_MEMBER.containsMatchIn(source) }
            .orEmpty()
        return EmbeddedCode.of(
            range,
            pipes(text, range),
            prefix = "($self",
            suffix = suffix,
        )
    }

    /** The fragments of a piece of template syntax of [kind]. */
    fun fragments(
        kind: IElementType,
        text: String,
    ): List<EmbeddedCode> {
        val all = TextRange(0, text.length)
        return when (kind) {
            AngularTokens.DECLARATION -> listOfNotNull(declaration(text, all))
            AngularTokens.EXPRESSION -> listOfNotNull(expression(text, all))
            AngularTokens.TRIGGERS -> {
                parts(text, all).mapNotNull { part ->
                    WHEN
                        .find(part.substring(text))
                        ?.let { expression(
                            text,
                            TextRange(
                                part.startOffset + it.value.length,
                                part.endOffset,
                            ),
                        ) }
                }
            }
            in WITH_HEADER -> header(text, all, kind == AngularTokens.LOOP)
            else -> emptyList()
        }
    }

    /**
     * The fragments of a template written in [range] of [text] (a string of TypeScript): its template syntax and its
     * bindings.
     */
    fun inline(
        text: String,
        range: TextRange,
    ): List<EmbeddedCode> {
        val lexer = AngularLexer()
        lexer.start(
            text,
            range.startOffset,
            range.endOffset,
            0,
        )
        val found = ArrayList<EmbeddedCode>()
        while (lexer.tokenType != null) {
            val start = lexer.tokenStart
            val token = text.substring(start, lexer.tokenEnd)
            val kind = lexer.tokenType
            val fragments = if (kind == AngularTokens.CONTENT) {
                BINDING
                    .findAll(token)
                    .flatMap {
                        val value = range(0, it.groups[2] ?: it.groups[3])
                        attribute(it.groupValues[1], token, value)
                    }
                    .toList()
            } else {
                fragments(kind ?: AngularTokens.CONTENT, token)
            }
            found += fragments.map { it.shiftRight(start) }
            lexer.advance()
        }
        return found
    }

    /** `name = expression` of a `@let`. */
    private fun declaration(
        text: String,
        range: TextRange,
    ): EmbeddedCode? {
        val equals = (range.startOffset until range.endOffset).firstOrNull { text[it] == '=' } ?: return null
        val value = expression(
            text,
            TextRange(equals + 1, range.endOffset),
        ) ?: return null
        return EmbeddedCode.of(
            TextRange(range.startOffset, equals + 1),
            prefix = "const ",
        ) + value
    }

    /** `item of items; track item.id; let i = $index`, `cond; as alias`, or one expression. */
    private fun header(
        text: String,
        range: TextRange,
        loop: Boolean,
    ): List<EmbeddedCode> {
        return parts(text, range).mapIndexedNotNull { index, part ->
            val source = part.substring(text)
            val item = FOR_ITEM
                .find(source)
                ?.takeIf { loop && index == 0 }
            val alias = ALIAS
                .find(source)
                ?.takeIf { !loop && index > 0 }
            val track = TRACK
                .find(source)
                ?.takeIf { loop }
            when {
                item != null -> iteration(text, part, item)
                alias != null -> EmbeddedCode.of(
                    range(part.startOffset, alias.groups[1]),
                    prefix = "const ",
                    suffix = " = 0;\n",
                )
                track != null -> expression(
                    text,
                    TextRange(
                        part.startOffset + track.value.length,
                        part.endOffset,
                    ),
                )
                loop && VARIABLES.containsMatchIn(source) -> EmbeddedCode.of(part, suffix = ";\n")
                loop || index > 0 -> null
                else -> expression(text, part)
            }
        }
    }

    private fun iteration(
        text: String,
        part: TextRange,
        item: MatchResult,
    ): EmbeddedCode? {
        val name = range(part.startOffset, item.groups[2])
        val items = expression(
            text,
            TextRange(
                part.startOffset + item.value.length,
                part.endOffset,
            ),
            suffix = ")) {}\n",
        )
            ?: return null
        return EmbeddedCode.of(
            name,
            prefix = "for (const ",
            suffix = " of ",
        ) + items
    }

    /** [range] cut at its top-level `;`. */
    private fun parts(
        text: String,
        range: TextRange,
    ): List<TextRange> {
        val cuts = ArrayList<Int>()
        scan(
            text,
            range,
        ) { at, c -> if (c == ';') cuts += at }
        return (listOf(range.startOffset) + cuts.map { it + 1 })
            .zip(cuts + range.endOffset)
            .map { (from, to) -> TextRange(from, to) }
    }

    /**
     * `| name: a : b` → `| name( a , b)`: the colons of a pipe become the punctuation of a call, in each pair of
     * brackets.
     */
    private fun pipes(
        text: String,
        range: TextRange,
    ): List<TextSpan> {
        val edits = ArrayList<TextSpan>()
        val open = ArrayDeque(listOf(Group()))

        fun close(at: Int) {
            if (open.last().arguments) edits += TextSpan(TextRange(at, at), ")")
            open.last().arguments = false
            open.last().ternaries = 0
        }
        var quote: Char? = null
        var at = range.startOffset
        while (at < range.endOffset) {
            val c = text[at]
            val group = open.last()
            val single = c == '|' && text.getOrNull(at + 1) != '|' && text.getOrNull(at - 1) != '|'
            val question = c == '?'
                && text.getOrNull(at + 1) != '.'
                && text.getOrNull(at + 1) != '?'
                && text.getOrNull(at - 1) != '?'
            when {
                quote != null && c == '\\' -> at++
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' || c == '`' -> quote = c
                c == '(' || c == '[' || c == '{' -> open += Group()
                c == ')' || c == ']' || c == '}' -> {
                    close(at)
                    if (open.size > 1) open.removeLast()
                }
                c == ',' -> {
                    close(at)
                    group.piped = false
                }
                single -> {
                    close(at)
                    group.piped = true
                }
                question && group.piped -> group.ternaries++
                c == ':' && group.piped && group.ternaries > 0 -> group.ternaries--
                c == ':' && group.piped -> {
                    val separator = if (group.arguments) "," else "("
                    edits += TextSpan(TextRange(at, at + 1), separator)
                    group.arguments = true
                }
            }
            at++
        }
        close(range.endOffset)
        return edits
    }

    private fun range(
        base: Int,
        group: MatchGroup?,
    ): TextRange {
        return group
            ?.range
            ?.let { TextRange(base + it.first, base + it.last + 1) }
            ?: TextRange.EMPTY_RANGE
    }

    /**
     * Calls [visit] for each character of [range] outside strings and nested brackets; stops at a closing bracket of
     * its own.
     */
    private fun scan(
        text: String,
        range: TextRange,
        visit: (Int, Char) -> Unit,
    ) {
        var depth = 0
        var quote: Char? = null
        var at = range.startOffset
        while (at < range.endOffset) {
            val c = text[at]
            when {
                quote != null && c == '\\' -> at++
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' || c == '`' -> quote = c
                c == '(' || c == '[' || c == '{' -> depth++
                (c == ')' || c == ']' || c == '}') && depth == 0 -> {
                    visit(at, c)
                    return
                }
                c == ')' || c == ']' || c == '}' -> depth--
                depth == 0 -> visit(at, c)
            }
            at++
        }
    }

    /** The brackets open at a point of an expression (or the expression itself): each has its own pipes. */
    private class Group {
        var arguments = false
        var piped = false
        var ternaries = 0
    }
}
