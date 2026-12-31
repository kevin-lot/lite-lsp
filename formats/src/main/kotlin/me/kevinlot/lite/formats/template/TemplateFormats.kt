package me.kevinlot.lite.formats.template

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.IElementType
import java.util.regex.Pattern
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.FmtLexer
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.Offsets
import me.kevinlot.lite.formats.PathLink
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.range

private const val TEMPLATE_COMMENT = """\{\{~?!--[\s\S]*?(?:--~?\}\}|\z)|\{\{~?![\s\S]*?(?:\}\}|\z)"""
private const val TEMPLATE_RAW_OPEN = "{{{{"

private const val TEMPLATE_SEGMENT = """\[[^\]\n]*]"""
private const val TEMPLATE_STRING = """"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"?|'[^'\\\n]*+(?:\\.[^'\\\n]*+)*+'?"""

val TEMPLATE_EXTENSIONS = listOf("handlebars", "hbs", "mustache")

/**
 * Handlebars and Mustache: `{{> name}}` → the inline partial of the file, else the partial file of the project; a name
 * inside `{{#each xs as |x i|}} … {{/each}}` → its block parameter. The text around the tags is colored as HTML.
 */
abstract class TemplateFormat(
    id: FormatId,
    displayName: String,
    extension: String,
) : Format(
    id,
    displayName,
    extension,
) {
    override val linker: Linker = TemplateLinker
    override val nameCategories = setOf(Cat.FUNCTION, Cat.STRING, Cat.VARIABLE)
    override val rules = emptyList<Rule>()

    override fun lexer(): FmtLexer {
        return TemplateLexer(this)
    }
}

/**
 * Two modes, text and tag. The mode at a restart offset is read back from the last `{{` or `}}` before it; an escaped
 * `\{{` and what a `{{{{raw}}}}` block holds are text.
 */
class TemplateLexer(
    format: Format,
) : FmtLexer(
    format,
) {
    private companion object {
        const val TEXT_STOPS = "\"'/<=>\\{"

        val COMMENT: Pattern = Pattern.compile(TEMPLATE_COMMENT)

        val TAG_RULES = listOf(
            Rule(TEMPLATE_STRING, Cat.STRING),
            Rule(TEMPLATE_SEGMENT, Cat.VARIABLE),
            Rule("""@[\w-]+""", Cat.META),
            Rule(
                """-?\d+(?:\.\d+)?(?![\w-])""",
                Cat.NUMBER,
            ),
            // possessive, as PARTIAL below
            Rule(
                """(?<=>[ \t]{0,8})[\w$-]+(?:[./][\w$-]+)*+""",
                Cat.FUNCTION,
            ),
            Rule(
                """(?<![\w$./-])(?:false|null|true|undefined)(?![\w$.-])""",
                Cat.CONSTANT,
            ),
            Rule(
                """(?<![\w$./-])(?:as|each|else|if|inline|this|unless|with)(?![\w$-]|=)""",
                Cat.KEYWORD,
            ),
            Rule(
                """[A-Za-z_][\w-]*(?==)""",
                Cat.ATTRIBUTE,
            ),
            Rule("""[A-Za-z_$][\w$-]*""", Cat.VARIABLE),
        )
        val TEXT_RULES = listOf(
            Rule(
                """<!--[\s\S]*?(?:-->|\z)""",
                Cat.COMMENT,
            ),
            Rule("""</?[A-Za-z][\w:-]*|/?>""", Cat.TAG),
            Rule(
                """[A-Za-z_:@][\w:.-]*(?==["'{])""",
                Cat.ATTRIBUTE,
            ),
            Rule(
                """(?<==)(?:"[^"{\n]*"|'[^'{\n]*')""",
                Cat.STRING,
            ),
        )
    }

    private var inside = false
    private var opensRaw = false
    private var raw = false
    private var tagRules: List<BoundRule> = emptyList()
    private var textRules: List<BoundRule> = emptyList()

    override fun next(): IElementType {
        whitespace()?.let { return it }
        val c = buf[pos]
        val category = when {
            raw && !(buf.startsWith(TEMPLATE_RAW_OPEN, pos) && closesRaw(buf, pos)) -> textToken()
            c == '{' && pos + 1 < end && buf[pos + 1] == '{' -> open()
            inside -> tagToken(c)
            c == '\\' && buf.startsWith("{{", pos + 1) && escapedMustache(buf, pos + 1) -> {
                pos += 1 + run('{', pos + 1)
                Cat.PUNCT
            }
            else -> textToken()
        }
        return token(category)
    }

    override fun reset(initialState: Int) {
        val before = buf.subSequence(0, pos)
        val open = before.lastIndexOf("{{")
        val rawOpen = before.lastIndexOf(TEMPLATE_RAW_OPEN)
        val rawOpened = rawOpen >= 0 && !closesRaw(buf, rawOpen)
        inside = open > before.lastIndexOf("}}") && !escapedMustache(before, open)
        raw = rawOpened && before.indexOf("}}", rawOpen) >= 0
        opensRaw = rawOpened && !raw
        tagRules = TAG_RULES.map { BoundRule(it, buf) }
        textRules = TEXT_RULES.map { BoundRule(it, buf) }
        super.reset(initialState)
    }

    private fun closesRaw(
        text: CharSequence,
        rawOpen: Int,
    ): Boolean {
        return text.getOrNull(rawOpen + TEMPLATE_RAW_OPEN.length) == '/'
    }

    private fun open(): Cat {
        val comment = COMMENT
            .matcher(buf)
            .region(pos, end)
        if (comment.lookingAt()) {
            pos = comment.end()
            inside = false
            return Cat.COMMENT
        }
        opensRaw = buf.startsWith(TEMPLATE_RAW_OPEN, pos) && !closesRaw(buf, pos)
        raw = false
        pos += run('{')
        inside = true
        return Cat.LBRACE
    }

    private fun run(
        c: Char,
        from: Int = pos,
    ): Int {
        return (from until minOf(end, from + 4))
            .takeWhile { buf[it] == c }
            .size
    }

    private fun tagToken(c: Char): Cat {
        if (c == '}' && run('}') >= 2) {
            pos += run('}')
            inside = false
            raw = opensRaw
            opensRaw = false
            return Cat.RBRACE
        }
        match(tagRules)?.let { return it }
        pos++
        return when (c) {
            '#',
            '&',
            '*',
            '/',
            '=',
            '>',
            '^',
            '|',
            '~' -> Cat.OPERATOR
            '(' -> Cat.LPAREN
            ')' -> Cat.RPAREN
            '[' -> Cat.LBRACKET
            ']' -> Cat.RBRACKET
            else -> Cat.PUNCT
        }
    }

    private fun textToken(): Cat {
        match(textRules)?.let { return it }
        pos++
        while (pos < end && !buf[pos].isWhitespace() && buf[pos] !in TEXT_STOPS) pos++
        return Cat.PUNCT
    }
}

object Handlebars : TemplateFormat(
    FormatId("Handlebars"),
    "Handlebars",
    "hbs",
) {
    override val blockComment = BlockComment("{{!--", "--}}")
}

object Mustache : TemplateFormat(
    FormatId("Mustache"),
    "Mustache",
    "mustache",
) {
    override val blockComment = BlockComment("{{!", "}}")
}

object TemplateLinker : Linker() {
    private val BLOCK_NAME = Regex("""[^\s~]+""")
    private val COMMENT = Regex(TEMPLATE_COMMENT)
    private val HEAD = Regex("""(?<![\w$.@/-])[A-Za-z_$][\w$-]*(?![\w$-]|\s*=)""")
    private val INLINE = Regex("""^\s*inline\s+(?:"([^"\n]+)"|'([^'\n]+)')""")
    private val OPENERS = setOf("#", "#*", "#>", "^")
    private val PARAMS = Regex("""\bas\s*\|([^|]*)\|""")

    // Possessive (`*+`): java.util.regex then keeps no stack frame for each turn of the group, and a name of 5 000 dots
    // overflowed the stack. Nothing follows the group, so giving back changes no match.
    private val PARTIAL = Regex("""^\s*(?:"([^"\n]+)"|'([^'\n]+)'|([\w$-]+(?:[./][\w$-]+)*+))""")
    private val QUOTED = Regex(""""[^"\n]*"|'[^'\n]*'|$TEMPLATE_SEGMENT""")
    private val RAW = Regex("""\{{4}(?!/)[^{}]*\}{4}([\s\S]*?)(?=\{{4}/|\z)""")
    private val TAG = Regex("""\{{2,4}~?[ \t]*(#>|#\*|[#/^>&])?([^{}]*)\}{2,4}""")
    private val WORD = Regex("""[A-Za-z_$][\w$-]*""")

    override fun links(
        text: CharSequence,
        fileName: String,
    ): Links {
        val commentRanges = COMMENT
            .findAll(text)
            .map { it.range }
        val comments = Offsets(commentRanges)
        val rawRanges = RAW
            .findAll(text)
            .mapNotNull { it.groups[1]?.range }
        val raw = Offsets(rawRanges)
        val tags = TAG
            .findAll(text)
            .filter { it.range.first !in comments && it.range.first !in raw && !escapedMustache(text, it.range.first) }
            .toList()

        val inline = tags
            .filter { it.groupValues[1] == "#*" }
            .mapNotNull { named(INLINE, it) }
            .map { (range, name) -> Decl(range, LinkKey("partial:$name")) }
        val inlineKeys = inline
            .map { it.key }
            .toSet()
        val partials = tags
            .filter { it.groupValues[1] == ">" || it.groupValues[1] == "#>" }
            .mapNotNull { named(PARTIAL, it) }
        val (local, files) = partials.partition { (_, name) -> LinkKey("partial:$name") in inlineKeys }

        val scopes = scopes(tags, text.length)
            .map { (tag, end) ->
                val parameters = parametersOf(tag)
                Scope(
                    tag.range.last + 1..end,
                    tag.range.first,
                    parameters,
                )
            }
            .filter { it.parameters.isNotEmpty() }
        val params = scopes.flatMap { scope ->
            scope
                .parameters
                .map { (range, name) ->
                    val key = scope
                        .keys
                        .getValue(name)
                    Decl(range, key)
                }
        }
        val uses = tags
            .filter { it.groupValues[1] != "/" }
            .flatMap { tag ->
                val body = tag.groups[2] ?: return@flatMap emptyList()
                val code = QUOTED.replace(
                    body.value,
                ) { " ".repeat(it.value.length) }
                HEAD
                    .findAll(code)
                    .mapNotNull { head ->
                        val offset = body.range.first + head.range.first
                        val key = scopes
                            .filter { offset in it.range && head.value in it.keys }
                            .maxByOrNull { it.start }
                            ?.keys
                            ?.get(head.value)
                        key?.let { Ref(
                            TextRange(offset, offset + head.value.length),
                            listOf(it),
                        ) }
                    }
                    .toList()
            }
        return Links(
            decls = inline + params,
            paths = files.map { (range, name) -> PathLink(range, LinkPath(name)) },
            refs = local.map { (range, name) -> Ref(range, listOf(LinkKey("partial:$name"))) } + uses,
        )
    }

    /** A partial is registered by name, whatever its folder: the nearest file named like it, `_name` included. */
    override fun resolvePath(
        file: PsiFile,
        path: LinkPath,
    ): PsiFileSystemItem? {
        val origin = file.originalFile.virtualFile ?: return null
        val names = listOf(path.name) + TEMPLATE_EXTENSIONS.flatMap { listOf("${path.name}.$it", "_${path.name}.$it") }
        val scope = GlobalSearchScope.projectScope(file.project)
        return names
            .flatMap { FilenameIndex.getVirtualFilesByName(it, scope) }
            .filter { !it.isDirectory && (path.folder.isEmpty() || it.parent?.path.orEmpty().endsWith("/${path.folder}")) }
            .nearestTo(origin)
            ?.let { PsiManager.getInstance(file.project).findFile(it) }
    }

    /** Block parameters are keyed by offset: they mean nothing in another file. */
    override fun scope(file: PsiFile): List<PsiFile> {
        return listOf(file)
    }

    /** `{{> footer}}` names `footer.hbs` or `_footer.hbs`: the extension and the underscore stay out of the tag. */
    override fun writtenName(
        old: LinkPath,
        newName: String,
    ): String {
        val bare = newName.takeIf { '.' in old.name } ?: newName.substringBeforeLast('.')
        return bare.takeIf { old.name.startsWith("_") } ?: bare.removePrefix("_")
    }

    private fun blockName(tag: MatchResult): String? {
        if (tag.groupValues[1] == "#*") return "inline"
        return BLOCK_NAME
            .find(tag.groupValues[2])
            ?.value
    }

    private fun named(
        pattern: Regex,
        tag: MatchResult,
    ): TextSpan? {
        val body = tag.groups[2] ?: return null
        val name = pattern
            .find(body.value)
            ?.groups
            ?.drop(1)
            ?.firstNotNullOfOrNull { it }
            ?: return null
        return TextSpan(
            range(body.range.first, name.range),
            name.value,
        )
    }

    private fun parametersOf(tag: MatchResult): List<TextSpan> {
        val body = tag.groups[2] ?: return emptyList()
        val list = PARAMS
            .find(body.value)
            ?.groups
            ?.get(1)
            ?: return emptyList()
        return WORD
            .findAll(list.value)
            .map { word ->
                val start = body.range.first + list.range.first + word.range.first
                TextSpan(
                    TextRange(start, start + word.value.length),
                    word.value,
                )
            }
            .toList()
    }

    /** The blocks: one that is never closed ends with the text. */
    private fun scopes(
        tags: List<MatchResult>,
        textEnd: Int,
    ): List<Opened> {
        val open = ArrayDeque<MatchResult>()
        val closed = mutableListOf<Opened>()
        for (tag in tags) {
            val sigil = tag.groupValues[1]
            if (sigil == "/") {
                val index = open.indexOfLast { blockName(it) == blockName(tag) }
                if (index >= 0) while (open.size > index) closed += Opened(open.removeLast(), tag.range.first)
                continue
            }
            if (sigil in OPENERS && tag.groupValues[2].isNotBlank()) open.addLast(tag)
        }
        return closed + open.map { Opened(it, textEnd) }
    }

    /** A block: the [tag] that opens it, and the offset of its [end]. */
    private data class Opened(
        val tag: MatchResult,
        val end: Int,
    )

    /** The tags a block's parameters are visible in, and the declaration key of each parameter. */
    private class Scope(
        val range: IntRange,
        val start: Int,
        val parameters: List<TextSpan>,
    ) {
        val keys = parameters.associate { (_, name) -> name to LinkKey("param:$name@$start") }
    }
}

/** Whether the mustache [brace] belongs to follows a lone backslash: it is then output as it is written. */
private fun escapedMustache(
    text: CharSequence,
    brace: Int,
): Boolean {
    val first = (brace downTo 1).firstOrNull { text[it - 1] != '{' } ?: return false
    return text[first - 1] == '\\' && text.getOrNull(first - 2) != '\\'
}
