package me.kevinlot.lite.formats.template

import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.tree.IElementType
import java.util.TreeMap
import java.util.regex.Matcher
import java.util.regex.Pattern
import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Fmt
import me.kevinlot.lite.formats.FmtFileType
import me.kevinlot.lite.formats.FmtLexer
import me.kevinlot.lite.formats.FmtToken
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.PathLink
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.range

/** Colors the text around the tags as the format the template generates. */
class JinjaHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(
        project: Project?,
        virtualFile: VirtualFile?,
    ): SyntaxHighlighter {
        return object : SyntaxHighlighterBase() {
            override fun getHighlightingLexer(): Lexer {
                val host = Jinja.hostOf(virtualFile?.name)
                return JinjaLexer(Jinja, host)
            }

            override fun getTokenHighlights(t: IElementType): Array<TextAttributesKey> {
                return pack((t as? FmtToken)?.cat?.key)
            }
        }
    }
}

/** Tags are found once per buffer, so a restart at any offset knows whether it is inside one. */
class JinjaLexer(
    format: Format,
    private val host: Format?,
) : FmtLexer(
    format,
) {
    private companion object {
        val TAG_RULES = listOf(
            Rule(
                """"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"?|'[^'\\\n]*+(?:\\.[^'\\\n]*+)*+'?""",
                Cat.STRING,
            ),
            Rule(
                """(?:0[bB][01_]+|0[oO][0-7_]+|0[xX][\da-fA-F_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][-+]?\d[\d_]*)?)(?!\w)""",
                Cat.NUMBER,
            ),
            Rule(
                """(?<![\w.])(?:False|None|True|false|none|true)(?!\w)""",
                Cat.CONSTANT,
            ),
            Rule(
                """(?<![\w.])(?:${Jinja.KEYWORDS.joinToString("|")})(?!\w)""",
                Cat.KEYWORD,
            ),
            Rule(
                """(?<=\|[ \t]{0,3})[A-Za-z_]\w*""",
                Cat.FUNCTION,
            ),
            Rule("""[A-Za-z_]\w*""", Cat.VARIABLE),
        )
    }

    private var hostRules: List<BoundRule> = emptyList()
    private var tagRules: List<BoundRule> = emptyList()
    private var tags = TreeMap<Int, JinjaTag>()

    override fun next(): IElementType {
        whitespace()?.let { return it }
        val c = buf[pos]
        val tag = tags
            .floorEntry(pos)
            ?.value
            ?.takeIf { pos <= it.range.last }
            ?: return token(textToken(c))
        val category = tagToken(tag, c)
        return token(category)
    }

    override fun reset(initialState: Int) {
        hostRules = host
            ?.rules
            .orEmpty()
            .map { BoundRule(it, buf) }
        tagRules = TAG_RULES.map { BoundRule(it, buf) }
        tags = JinjaTags
            .of(buf)
            .associateByTo(TreeMap()) { it.range.first }
        super.reset(initialState)
    }

    private fun tagToken(
        tag: JinjaTag,
        c: Char,
    ): Cat {
        val tagEnd = minOf(tag.range.last + 1, end)
        if (tag.kind == '#') {
            pos = tagEnd
            return Cat.COMMENT
        }
        if (pos < tag.body.first) {
            pos = minOf(tag.body.first, end)
            return Cat.LBRACE
        }
        if (pos > tag.body.last) {
            pos = tagEnd
            return Cat.RBRACE
        }
        val bodyEnd = minOf(tag.body.last + 1, end)
        match(
            tagRules,
            limit = bodyEnd,
            lineStart = false,
        )?.let { return it }
        pos++
        return when (c) {
            '!',
            '%',
            '*',
            '+',
            '-',
            '/',
            '<',
            '=',
            '>',
            '|',
            '~' -> Cat.OPERATOR
            '(' -> Cat.LPAREN
            ')' -> Cat.RPAREN
            '[' -> Cat.LBRACKET
            ']' -> Cat.RBRACKET
            else -> Cat.PUNCT
        }
    }

    /** The generated text, colored with the rules of its own format up to the next tag. */
    private fun textToken(c: Char): Cat {
        val nextTag = tags.ceilingKey(pos) ?: end
        val limit = minOf(nextTag, end)
        val lineStart = onlyIndentBefore()
        match(hostRules, lineStart, limit)?.let { return it }
        if (host != null && (c.isLetterOrDigit() || c == '_')) {
            while (pos < limit && (buf[pos].isLetterOrDigit() || buf[pos] == '_' || buf[pos] == '-')) pos++
            return Cat.WORD
        }
        pos++
        if (host != null) return Cat.PUNCT
        while (pos < limit && !buf[pos].isWhitespace()) pos++
        return Cat.PUNCT
    }
}

/** A tag with its delimiters: [kind] is `%` (statement), `{` (expression) or `#` (comment). */
class JinjaTag(
    val range: IntRange,
    val kind: Char,
    val body: IntRange,
)

/**
 * Jinja2: a name → its variable, parameter or `macro`; `m.name` → the imported template; a block → the extended block. It reads `{% %}`,
 * `{{ }}`, `{# #}`, or `<% %>`, `<< >>`, `<# #>` when `{{ }}` belongs to the output (GitHub workflows).
 */
object Jinja : Format(
    FormatId("Jinja"),
    "Jinja2",
    "j2",
) {
    override val blockComment = BlockComment("{#", "#}")
    override val nameCategories = setOf(Cat.STRING, Cat.VARIABLE)
    override val rules = emptyList<Rule>()

    val EXTENSIONS = listOf("j2", "jinja", "jinja2")

    val KEYWORDS = listOf(
        "and",
        "as",
        "autoescape",
        "block",
        "call",
        "context",
        "elif",
        "else",
        "endautoescape",
        "endblock",
        "endcall",
        "endfilter",
        "endfor",
        "endif",
        "endmacro",
        "endraw",
        "endset",
        "endwith",
        "extends",
        "filter",
        "for",
        "from",
        "if",
        "ignore",
        "import",
        "in",
        "include",
        "is",
        "macro",
        "missing",
        "not",
        "or",
        "raw",
        "recursive",
        "required",
        "scoped",
        "set",
        "with",
        "without",
    )

    override val linker: Linker
        get() {
            return JinjaLinker
        }

    /** The format of the generated text, from the name under the template extension (`release.yml.j2` is YAML). */
    fun hostOf(fileName: String?): Format? {
        val inner = fileName
            ?.substringBeforeLast('.', "")
            ?.takeIf { '.' in it }
            ?: return null
        return (FileTypeManager.getInstance().getFileTypeByFileName(inner) as? FmtFileType)
            ?.format
            ?.takeIf { it != Jinja }
    }

    override fun lexer(): FmtLexer {
        return JinjaLexer(this, host = null)
    }
}

object JinjaLinker : Linker() {
    private const val CLOSERS = ")]}"
    private const val MAX_LINEAGE = 16
    private const val OPENERS = "([{"

    private val BLOCK = Regex("""^\s*(?:block|endblock)\s+([A-Za-z_]\w*)""")
    private val CALL = Regex("""^\s*call\s*\(([^)]*)\)""")
    private val CONSTANTS = setOf(
        "False",
        "None",
        "True",
        "false",
        "none",
        "true",
    )
    private val FOR = Regex("""^\s*for\s+([\w\s,()]+?)\s+in\b""")
    private val FROM = Regex(
        """^\s*from\s.+?\simport\s+(.+)$""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val IMPORT_AS = Regex(
        """^\s*import\s.+?\sas\s+([A-Za-z_]\w*)""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val IMPORTED = Regex("""(?<![\w.])([A-Za-z_]\w*)(?:\s+as\s+([A-Za-z_]\w*))?""")
    private val MACRO = Regex("""^\s*macro\s+(\w+)\s*\(([\s\S]*)\)\s*$""")
    private val MEMBER = Regex("""(?<![\w.])([A-Za-z_]\w*)\s*\.\s*([A-Za-z_]\w*)""")
    private val NAME = Regex("""(?<![\w.])(?<!\|[ \t]{0,3})[A-Za-z_]\w*+(?!\s*=(?!=))""")
    private val PARAMETER = Regex("""(?:^|,)\s*([A-Za-z_]\w*)""")
    private val PATH = Regex("""^\s*(?:extends|from|import|include)\s+(?:"([^"\n]+)"|'([^'\n]+)')""")
    private val QUOTED = Regex(""""[^"\n]*"|'[^'\n]*'""")
    private val RESERVED = Jinja.KEYWORDS.toSet() + CONSTANTS
    private val SCOPES = setOf("call", "for", "macro", "with")
    private val SET = Regex("""^\s*set\s+([\w\s,]+?)\s*(?:=(?!=)|$)""")
    private val STATEMENT = Regex("""^\s*(\w+)""")
    private val WITH = Regex("""(?:^\s*with\s|,)\s*([A-Za-z_]\w*)\s*=(?!=)""")
    private val WORD = Regex("""[A-Za-z_]\w*""")

    override fun links(
        text: CharSequence,
        fileName: String,
    ): Links {
        val tags = statements(text)
        val blocks = blocks(tags, text.length)
        val macros = tags
            .filter { it.statement == "macro" }
            .mapNotNull { tag -> MACRO.find(tag.code)?.groups?.get(1)?.let { TextSpan(
                range(tag.tag.body.first, it.range),
                it.value,
            ) } }
        val imports = tags
            .filter { it.statement == "from" }
            .flatMap { imported(it) }
        // a block of a template that extends another one belongs to that one
        val extends = tags.any { it.statement == "extends" }
        val (inherited, own) = tags.mapNotNull { templateBlock(it) }.partition { extends }

        val writes = (
            tags.flatMap { writes(it, blocks) }
            + imports.mapNotNull { it.alias }.map { (range, name) -> Write(range, LinkKey("var:$name")) }
            + own
        )
        val ordered = writes.sortedBy { it.range.startOffset }
        val firsts = ordered
            .distinctBy { it.key }
            .toSet()
        val declared = firsts
            .map { it.key }
            .toSet()
        val taken = (
            (ordered + inherited).map { it.range.startOffset }
            + macros.map { it.range.startOffset }
            + imports.map { it.name.range.startOffset }
        )
            .toSet()

        val uses = tags.flatMap { tag ->
            NAME
                .findAll(tag.code)
                .filter { it.value !in RESERVED && tag.tag.body.first + it.range.first !in taken }
                .map { name ->
                    val offset = tag.tag.body.first + name.range.first
                    val keys = keys(name.value, offset, blocks, declared)
                    Ref(
                        TextRange(offset, offset + name.value.length),
                        keys,
                    )
                }
        }
        return Links(
            decls = firsts.map { Decl(it.range, it.key) } + macros.map { (range, name) -> Decl(
                range,
                LinkKey("macro:$name"),
            ) },
            paths = tags.mapNotNull { tag -> tag.path?.let { PathLink(
                range(tag.tag.body.first, it.range),
                LinkPath(it.value),
            ) } },
            refs = (
                (ordered.filterNot { it in firsts } + inherited).map { Ref(it.range, listOf(it.key)) }
                + imports.map { Ref(
                    it.name.range,
                    listOf(
                        LinkKey("macro:${it.name.text}"),
                        LinkKey("var:${it.name.text}"),
                    ),
                ) }
                + members(tags)
                + uses
            ),
        )
    }

    override fun resolve(
        file: PsiFile,
        ref: Ref,
    ): List<PsiElement> {
        return ref
            .keys
            .firstNotNullOfOrNull { declarations(file, it) }
            .orEmpty()
    }

    /**
     * Beside the template, else the nearest project file whose path ends like the name (the loader's root is not
     * known).
     */
    override fun resolvePath(
        file: PsiFile,
        path: LinkPath,
    ): PsiFileSystemItem? {
        super.resolvePath(file, path)?.let { return it }
        val origin = file.originalFile.virtualFile ?: return null
        val scope = GlobalSearchScope.projectScope(file.project)
        return FilenameIndex
            .getVirtualFilesByName(path.name, scope)
            .filter { !it.isDirectory && (path.folder.isEmpty() || it.parent?.path.orEmpty().endsWith("/${path.folder}")) }
            .nearestTo(origin)
            ?.let { PsiManager.getInstance(file.project).findFile(it) }
    }

    private fun blocks(
        tags: List<Tag>,
        textEnd: Int,
    ): List<Block> {
        val open = ArrayDeque<Tag>()
        val closed = mutableListOf<Block>()
        for (tag in tags) {
            val statement = tag.statement ?: continue
            if (statement in SCOPES) {
                open.addLast(tag)
                continue
            }
            if (!statement.startsWith("end")) continue
            val index = open.indexOfLast { it.statement == statement.removePrefix("end") }
            if (index < 0) continue
            while (open.size > index) {
                val opening = open.removeLast()
                closed += Block(opening, tag.start)
            }
        }
        return closed + open.map { Block(it, textEnd) }
    }

    /**
     * A scoped key means nothing in another file; the other names are shared with the imported and included templates.
     */
    private fun declarations(
        file: PsiFile,
        key: LinkKey,
    ): List<PsiElement>? {
        return when {
            key.kind == "member" -> memberDeclarations(file, key.name)
            key.kind == "block" -> lineage(file).firstNotNullOfOrNull { declarationsIn(listOf(it), key) }
            '@' in key.value -> declarationsIn(listOf(file), key)
            else -> {
                val scope = Fmt.scope(file)
                declarationsIn(scope, key)
            }
        }
    }

    private fun declarationsIn(
        files: List<PsiFile>,
        key: LinkKey,
    ): List<PsiElement>? {
        return Fmt
            .declarations(files, Jinja, key)
            .takeIf { it.isNotEmpty() }
    }

    private fun extended(file: PsiFile): PsiFile? {
        val path = statements(file.text)
            .firstOrNull { it.statement == "extends" }
            ?.path
            ?: return null
        return resolvePath(file, LinkPath(path.value)) as? PsiFile
    }

    private fun imported(tag: Tag): List<Imported> {
        val list = FROM
            .find(tag.code)
            ?.groups
            ?.get(1)
            ?: return emptyList()
        return IMPORTED
            .findAll(list.value)
            .filter { it.groupValues[1] !in RESERVED }
            .mapNotNull { item ->
                val name = item.groups[1] ?: return@mapNotNull null
                val base = tag.tag.body.first + list.range.first
                val alias = item
                    .groups[2]
                    ?.let { TextSpan(range(base, it.range), it.value) }
                val nameRange = range(base, name.range)
                Imported(TextSpan(nameRange, name.value), alias)
            }
            .toList()
    }

    /** The innermost block declaring [name] first, then the template's own names and its macros. */
    private fun keys(
        name: String,
        offset: Int,
        blocks: List<Block>,
        declared: Set<LinkKey>,
    ): List<LinkKey> {
        val scoped = blocks
            .filter { offset in it }
            .sortedByDescending { it.open.start }
            .map { LinkKey("var:$name@${it.open.start}") }
            .filter { it in declared }
        return scoped + listOf(
            LinkKey("var:$name"),
            LinkKey("macro:$name"),
        )
    }

    /** The template and the ones it extends, nearest first. */
    private fun lineage(file: PsiFile): List<PsiFile> {
        return generateSequence(file) { extended(it) }
            .take(MAX_LINEAGE)
            .distinct()
            .toList()
    }

    /** [member] is `name@path`: a macro or a variable of the template imported from that path. */
    private fun memberDeclarations(
        file: PsiFile,
        member: String,
    ): List<PsiElement>? {
        val templatePath = LinkPath(member.substringAfter('@'))
        val template = resolvePath(file, templatePath) as? PsiFile ?: return null
        val name = member.substringBefore('@')
        return listOf(
            LinkKey("macro:$name"),
            LinkKey("var:$name"),
        )
            .firstNotNullOfOrNull { declarationsIn(listOf(template), it) }
    }

    /** `m.name` after `import "m.j2" as m`: a name of that template. */
    private fun members(tags: List<Tag>): List<Ref> {
        val templates = tags
            .filter { it.statement == "import" }
            .mapNotNull { tag ->
                val alias = IMPORT_AS
                    .find(tag.code)
                    ?.groupValues
                    ?.get(1)
                    ?: return@mapNotNull null
                tag
                    .path
                    ?.let { alias to it.value }
            }
            .toMap()
        return tags
            .takeIf { templates.isNotEmpty() }
            .orEmpty()
            .flatMap { tag ->
                MEMBER
                    .findAll(tag.code)
                    .mapNotNull { use ->
                        val path = templates[use.groupValues[1]] ?: return@mapNotNull null
                        use
                            .groups[2]
                            ?.let { Ref(
                                range(tag.tag.body.first, it.range),
                                listOf(LinkKey("member:${it.value}@$path")),
                            ) }
                    }
            }
    }

    private fun parameters(
        tag: Tag,
        list: MatchGroup?,
    ): List<TextSpan> {
        list ?: return emptyList()
        return PARAMETER
            .findAll(list.value)
            .mapNotNull { it.groups[1] }
            .map { name ->
                val start = tag.tag.body.first + list.range.first + name.range.first
                TextSpan(
                    TextRange(start, start + name.value.length),
                    name.value,
                )
            }
            .toList()
    }

    private fun statements(text: CharSequence): List<Tag> {
        return JinjaTags
            .of(text)
            .filter { it.kind != '#' }
            .map { Tag(it, text) }
    }

    private fun templateBlock(tag: Tag): Write? {
        if (tag.statement != "block" && tag.statement != "endblock") return null
        return BLOCK
            .find(tag.code)
            ?.groups
            ?.get(1)
            ?.let { Write(
                range(tag.tag.body.first, it.range),
                LinkKey("block:${it.value}"),
            ) }
    }

    /** `set` writes into the enclosing macro (or the template); the other names belong to the block their tag opens. */
    private fun writes(
        tag: Tag,
        blocks: List<Block>,
    ): List<Write> {
        val macro = blocks
            .filter { it.isMacro && tag.start in it }
            .maxByOrNull { it.open.start }
        val outer = macro
            ?.let { "@${it.open.start}" }
            .orEmpty()
        return when (tag.statement) {
            "call" -> {
                val list = CALL
                    .find(tag.shallow(1))
                    ?.groups
                    ?.get(1)
                parameters(tag, list).map { (range, name) -> Write(range, LinkKey("var:$name@${tag.start}")) }
            }
            "for" -> {
                FOR
                    .find(tag.code)
                    ?.groups
                    ?.get(1)
                    ?.let { tag.words(it) }
                    .orEmpty()
                    .map { (range, name) -> Write(range, LinkKey("var:$name@${tag.start}")) }
            }
            "import" -> {
                IMPORT_AS
                    .find(tag.code)
                    ?.groups
                    ?.get(1)
                    ?.let { listOf(Write(
                        range(tag.tag.body.first, it.range),
                        LinkKey("var:${it.value}$outer"),
                    )) }
                    .orEmpty()
            }
            "macro" -> {
                val list = MACRO
                    .find(tag.shallow(1))
                    ?.groups
                    ?.get(2)
                parameters(tag, list).map { (range, name) -> Write(range, LinkKey("var:$name@${tag.start}")) }
            }
            "set" -> {
                SET
                    .find(tag.code)
                    ?.groups
                    ?.get(1)
                    ?.let { tag.words(it) }
                    .orEmpty()
                    .map { (range, name) -> Write(range, LinkKey("var:$name$outer")) }
            }
            "with" -> {
                val items = tag.shallow(0)
                WITH
                    .findAll(items)
                    .mapNotNull { it.groups[1] }
                    .map { Write(
                        range(tag.tag.body.first, it.range),
                        LinkKey("var:${it.value}@${tag.start}"),
                    ) }
                    .toList()
            }
            else -> emptyList()
        }
    }

    /** A `call`, `for`, `macro` or `with` block: its opening tag and where the names it declares stop being visible. */
    private class Block(
        val open: Tag,
        val end: Int,
    ) {
        val isMacro: Boolean
            get() {
                return open.statement == "macro"
            }

        operator fun contains(offset: Int): Boolean {
            return offset > open.tag.range.last && offset < end
        }
    }

    private class Imported(
        val name: TextSpan,
        val alias: TextSpan?,
    )

    /** A statement or expression tag, its text and the same text with the strings blanked. */
    private class Tag(
        val tag: JinjaTag,
        text: CharSequence,
    ) {
        val body: String = text
            .subSequence(tag.body.first, tag.body.last + 1)
            .toString()
        val code: String = QUOTED.replace(body) { " ".repeat(it.value.length) }
        val statement: String? = STATEMENT
            .find(code)
            ?.groupValues
            ?.get(1)
            ?.takeIf { tag.kind == '%' }
        val path: MatchGroup?
            get() {
                return PATH
                    .find(body)
                    ?.groups
                    ?.drop(1)
                    ?.firstNotNullOfOrNull { it }
            }

        val start: Int
            get() {
                return tag.range.first
            }

        /** [code] with what lies deeper than [depth] brackets blanked: the commas left separate the tag's own items. */
        fun shallow(depth: Int): String {
            var level = 0
            val kept = CharArray(
                code.length,
            ) { i ->
                val c = code[i]
                if (c in CLOSERS) level--
                val visible = level <= depth
                if (c in OPENERS) level++
                c.takeIf { visible } ?: ' '
            }
            return String(kept)
        }

        fun words(group: MatchGroup): List<TextSpan> {
            return WORD
                .findAll(group.value)
                .map { word ->
                    val start = tag.body.first + group.range.first + word.range.first
                    TextSpan(
                        TextRange(start, start + word.value.length),
                        word.value,
                    )
                }
                .toList()
        }
    }

    /** A place a name is written, and the key of the scope it belongs to. */
    private class Write(
        val range: TextRange,
        val key: LinkKey,
    )
}

object JinjaTags {
    private const val CLOSERS = ")]}"

    /** How far past its first closing delimiter a tag looks for a close outside its strings and brackets. */
    private const val MAX_INNER = 256

    /** The characters of a string that a tag skips: a close in a longer string ends the tag. */
    private const val MAX_STRING = 4_096
    private const val OPENERS = "([{"
    private const val TRIM = "-+"
    private val CUSTOM = Delimiters(
        '>',
        endRaw = """<%[-+]?\s*endraw\s*[-+]?%>""",
        open = """<[#%<]""",
        variableOnOneLine = true,
    )

    private val CUSTOM_STATEMENT =
        Regex("""<%[-+]?\s*(?:end\w+|block|call|extends|filter|for|from|if|import|include|macro|raw|set|with)\b""")

    private val CUSTOM_VARIABLE = Regex("""<<[ \t]*[\w('"][^\n]*?>>""")

    // `${{ … }}` is a GitHub Actions expression, never a Jinja one
    private val DEFAULT = Delimiters(
        '}',
        endRaw = """\{%[-+]?\s*endraw\s*[-+]?%}""",
        open = """\{[#%]|(?<!\$)\{\{""",
        variableOnOneLine = false,
    )

    private val DEFAULT_STATEMENT = Regex("""\{%[-+]?\s*\w""")
    private val RAW = Regex("""\s*raw\s*""")
    private val STRING: Pattern = Pattern.compile(""""[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"|'[^'\\\n]*+(?:\\.[^'\\\n]*+)*+'""")

    /** The tags of [text]; what a `raw` block holds is text. */
    fun of(text: CharSequence): List<JinjaTag> {
        val delimiters = when {
            CUSTOM_STATEMENT.containsMatchIn(text) -> CUSTOM
            CUSTOM_VARIABLE.containsMatchIn(text) && !DEFAULT_STATEMENT.containsMatchIn(text) -> CUSTOM
            else -> DEFAULT
        }
        val closes = Closes(text)
        val tags = mutableListOf<JinjaTag>()
        var from = 0
        while (true) {
            val open = delimiters
                .open
                .find(text, from)
                ?.range
                ?.first
                ?: break
            val tag = tagAt(closes, open, delimiters)
            from = when {
                tag == null -> open + 1
                opensRaw(tag, text) -> delimiters.endRaw.find(text, tag.range.last + 1)?.range?.first ?: text.length
                else -> tag.range.last + 1
            }
            tag?.let { tags += it }
        }
        return tags
    }

    /**
     * Where [close] ends a tag: outside its strings and brackets when they are balanced, else at its first occurrence.
     */
    private fun closeOf(
        closes: Closes,
        from: Int,
        limit: Int,
        close: String,
    ): Int? {
        var first = closes
            .after(close, from)
            ?.takeIf { it in from..limit - close.length }
            ?: return null
        val text = closes.text
        val string = STRING.matcher(text)
        val expected = ArrayDeque<Char>()
        val failed = mutableMapOf<Char, Int>()
        // `>` is no bracket: with `<% ( %>`, each tag read up to the end of the text
        var scanEnd = minOf(limit, first + MAX_INNER)
        var i = from
        while (i < scanEnd) {
            val c = text[i]
            if (expected.isEmpty() && text.startsWith(close, i)) return i
            when {
                (c == '"' || c == '\'') && i >= failed.getOrDefault(c, 0) -> {
                    val quote = i
                    val stringLimit = minOf(limit, i + MAX_STRING)
                    i = skipString(text, string, i, stringLimit, failed)
                    // a close in a string is no candidate: the scan goes on up to the next close after the string
                    if (first in quote..i) first = closes.after(close, i + 1)?.takeIf { it <= limit - close.length }
                        ?: return first
                    scanEnd = minOf(limit, first + MAX_INNER)
                }
                c in OPENERS -> {
                    val closer = CLOSERS[OPENERS.indexOf(c)]
                    expected.addLast(closer)
                }
                c in CLOSERS && expected.removeLastOrNull() != c -> break
            }
            i++
        }
        return first
    }

    private fun opensRaw(
        tag: JinjaTag,
        text: CharSequence,
    ): Boolean {
        return tag.kind == '%' && RAW.matches(text.subSequence(tag.body.first, tag.body.last + 1))
    }

    /**
     * The last offset of the string at [start], else [start]. A string that fails has no closing quote up to the line
     * end, and no later string of its quote has one either: [failed] keeps that end, so `"\"\"\"…` costs one scan.
     */
    private fun skipString(
        text: CharSequence,
        string: Matcher,
        start: Int,
        end: Int,
        failed: MutableMap<Char, Int>,
    ): Int {
        if (string.region(start, end).lookingAt()) return string.end() - 1
        failed[text[start]] = text
            .indexOf('\n', start)
            .takeIf { it in start until end }
            ?: end
        return start
    }

    private fun tag(
        text: CharSequence,
        range: IntRange,
        kind: Char,
    ): JinjaTag {
        val open = 2 + trimLength(text[range.first + 2])
        val close = 2 + trimLength(text[range.last - 2])
        val bodyStart = minOf(range.first + open, range.last + 1)
        return JinjaTag(
            range,
            kind,
            bodyStart..maxOf(bodyStart - 1, range.last - close),
        )
    }

    private fun tagAt(
        closes: Closes,
        start: Int,
        delimiters: Delimiters,
    ): JinjaTag? {
        val text = closes.text
        val kind = when (val c = text[start + 1]) {
            '#',
            '%' -> c
            else -> '{'
        }
        val close = when (kind) {
            '{' -> "${delimiters.closer}${delimiters.closer}"
            else -> "$kind${delimiters.closer}"
        }
        val limit = if (kind == '{' && delimiters.variableOnOneLine) {
            text
                .indexOf('\n', start)
                .takeIf { it >= 0 }
                ?: text.length
        } else {
            text.length
        }
        val found = if (kind == '#') closes.after(close, start + 2) else closeOf(closes, start + 2, limit, close)
        val end = found ?: return null
        return tag(text, start..end + 1, kind)
    }

    private fun trimLength(c: Char): Int {
        if (c in TRIM) return 1
        return 0
    }

    /**
     * The next closing delimiter after an offset, cached: the search starts move forward, so a text with many opens and
     * no close costs one scan, not one scan for each open.
     */
    private class Closes(
        val text: CharSequence,
    ) {
        private val found = mutableMapOf<String, Int>()

        fun after(
            close: String,
            from: Int,
        ): Int? {
            val known = found[close]
            if (known != null && (known < 0 || known >= from)) return known.takeIf { it >= 0 }
            val index = text.indexOf(close, from)
            found[close] = index
            return index.takeIf { it >= 0 }
        }
    }

    /**
     * A delimiter set: where a tag may open, the character its closing delimiters end with, the tag ending a raw block.
     */
    private class Delimiters(
        val closer: Char,
        val variableOnOneLine: Boolean,
        open: String,
        endRaw: String,
    ) {
        val endRaw = Regex(endRaw)
        val open = Regex(open)
    }
}
