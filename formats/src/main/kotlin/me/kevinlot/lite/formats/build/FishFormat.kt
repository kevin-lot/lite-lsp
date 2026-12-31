package me.kevinlot.lite.formats.build

import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import java.util.regex.Pattern
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Fmt
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.Offsets
import me.kevinlot.lite.formats.PathLink
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.findItem
import me.kevinlot.lite.formats.range
import me.kevinlot.lite.formats.ranges

/**
 * fish: a command → its `function`, `$x` → its first `set`/`for`/`read`/`function -a`, `source file` → the file. A
 * local variable belongs to its function. Functions and globals are shared across the project: see doc/languages.md.
 */
object Fish : Format(
    FormatId("Fish"),
    "fish",
    "fish",
) {
    private const val COMMAND = """[A-Za-z_][\w:.-]*"""
    private const val FLAG = """-{1,2}[\w-]{1,24}"""

    // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
    private const val FLAGS = """(?:-{1,2}[\w-]+[ \t]+)*+"""

    private const val NAME = """[A-Za-z_]\w*"""

    override val lineComment = "#"
    override val nameCategories = setOf(
        Cat.VARIABLE,
        Cat.WORD,
        Cat.DECL,
        Cat.STRING,
        Cat.KEY,
    )

    private val KEYWORDS = listOf(
        "and",
        "begin",
        "break",
        "builtin",
        "case",
        "command",
        "continue",
        "else",
        "end",
        "exec",
        "for",
        "function",
        "if",
        "in",
        "not",
        "or",
        "return",
        "set",
        "source",
        "switch",
        "while",
    )

    // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
    private val ARGUMENT_NAMES = Regex("""(?:-a|--argument-names)((?:[ \t]+$NAME)++)""")
    private val ASSIGNMENT = Regex("""\bset[ \t]+($FLAGS)($NAME)""")
    private val BLOCK_WORD = Regex("""(?m)(?:^|;)[ \t]*(begin|end|for|function|if|switch|while)\b""")
    private val COMMAND_WORD = Regex("""(?m)(?:^|[;|&(]|\b(?:and|begin|command|else|if|not|or|while)\b)[ \t]*($COMMAND)(?![\w/=])""")
    private val DEAD_TEXT = Regex(""""[^"\\]*+(?:\\.[^"\\]*+)*+"|'[^'\\]*+(?:\\.[^'\\]*+)*+'|(?<![\w$])#[^\n]*""")
    private val DECLARATIONS = listOf(
        ASSIGNMENT,
        Regex("""\bfor[ \t]+()($NAME)[ \t]+in\b"""),
        Regex("""\bread[ \t]+($FLAGS)($NAME)"""),
    )
    private val FUNCTION = Regex("""(?m)^[ \t]*function[ \t]+($COMMAND)""")
    private val FUNCTION_HEAD = Regex("""(?m)^[ \t]*function[ \t]+$COMMAND((?:[ \t]+[^\n;#]+)?)""")
    private val LOCAL_FLAG = Regex("""(?:^|[ \t])(?:-[a-zA-Z]*l[a-zA-Z]*|--local)(?=[ \t])""")
    private val QUERY_FLAG = Regex("""(?:^|[ \t])(?:-[a-zA-Z]*[qe][a-zA-Z]*|--query|--erase)(?=[ \t])""")
    private val SOURCE = Regex("""(?m)(?:^|[;|&(])[ \t]*(?:source|\.)[ \t]+([^\s;|&"'$()]+)""")
    private val VARIABLE = Regex("""\$+($NAME)""")
    private val WORD = Regex(NAME)

    override val rules = listOf(
        Rule("""(?<![\w$])#[^\n]*""", Cat.COMMENT),
        Rule(
            """'[^'\\]*+(?:\\.[^'\\]*+)*+'?""",
            Cat.STRING,
        ),
        Rule(
            """"[^"\\]*+(?:\\.[^"\\]*+)*+"?""",
            Cat.STRING,
        ),
        // start only at the start of a run: a run that fails at each of its offsets is quadratic
        Rule("""(?<!\$)\$+$NAME""", Cat.VARIABLE),
        Rule(
            """(?<=\bfunction[ \t])$COMMAND""",
            Cat.DECL,
        ),
        // the name written by `set`/`for`/`read`, after up to two flags (a look-behind cannot repeat a group)
        Rule(
            """(?:(?<=\b(?:set|for|read) )|(?<=\b(?:set|read) $FLAG )|(?<=\b(?:set|read) $FLAG $FLAG ))$NAME(?=[ \t]|$)""",
            Cat.KEY,
            flags = Pattern.MULTILINE,
        ),
        Rule(
            """(?:${KEYWORDS.joinToString("|")})(?![\w:.-])""",
            Cat.KEYWORD,
        ),
        Rule("""--?[A-Za-z][\w-]*""", Cat.ATTRIBUTE),
        // paths (`./lib.fish`, `~/x/y.fish`, `conf.d/a.fish`): one token, so that they can be followed possessive
        // groups: a path of 5 000 parts overflowed the stack
        Rule(
            """(?<![\w$(.-])(?:~|[\w-]+|\.{1,2})?(?:/[\w.-]+)++/?|(?<![\w$(.-])[\w-]+(?:\.[\w-]+)++""",
            Cat.WORD,
        ),
        Rule(COMMAND, Cat.WORD),
        Rule(R.NUMBER, Cat.NUMBER),
    )

    override val linker = object : Linker() {
        override fun links(
            text: CharSequence,
            fileName: String,
        ): Links {
            val deadRanges = DEAD_TEXT
                .findAll(text)
                .filterNot { it.value.startsWith('"') }
                .map { it.range }
            val dead = Offsets(deadRanges)
            val live = { offset: Int -> offset !in dead }
            val functions = functionRanges(text, live)
            val scoped = { name: String, offset: Int -> functions.lastOrNull { offset in it }?.let { LinkKey("var:$name@${it.first}") } }

            // every place a variable is written, keyed by the function it is local to
            val writes = (
                DECLARATIONS
                    .flatMap { pattern -> pattern.findAll(text).toList() }
                    .filter { live(it.range.first) && !QUERY_FLAG.containsMatchIn(it.groupValues[1]) }
                    .mapNotNull { m ->
                        val name = m.groups[2] ?: return@mapNotNull null
                        val local = m.value.startsWith("for") || LOCAL_FLAG.containsMatchIn(" " + m.groupValues[1])
                        val key = scoped(name.value, name.range.first)?.takeIf { local } ?: LinkKey("var:${name.value}")
                        Decl(range(0, name.range), key)
                    }
                + FUNCTION_HEAD.findAll(text)
                    .filter { live(it.range.first) }
                    .flatMap { m ->
                        val arguments = m.groups[1] ?: return@flatMap emptyList()
                        val names = ARGUMENT_NAMES
                            .find(arguments.value)
                            ?.groups
                            ?.get(1)
                            ?: return@flatMap emptyList()
                        WORD
                            .findAll(names.value)
                            .map { n ->
                                val start = arguments.range.first + names.range.first + n.range.first
                                Decl(
                                    TextRange(start, start + n.value.length),
                                    LinkKey("var:${n.value}@${m.range.first}"),
                                )
                            }
                            .toList()
                    }
            )
            // the first write of a name in its scope declares it; the later ones refer to it
            val ordered = writes.sortedBy { it.range.startOffset }
            val firsts = ordered.distinctBy { it.key }
            val declaring = firsts.toSet()
            val decls = (
                firsts
                + FUNCTION.ranges(text).filter { (r, _) -> live(r.startOffset) }.map { (r, n) -> Decl(
                    r,
                    LinkKey("fn:$n"),
                ) }
            )
            val declaredLocally = firsts
                .map { it.key }
                .filter { '@' in it.value }
                .toSet()
            val keysOf = { name: String, offset: Int ->
                val local = scoped(name, offset)?.takeIf { it in declaredLocally }
                listOfNotNull(local, LinkKey("var:$name"))
            }
            val refs = (
                ordered.filterNot { it in declaring }.map { (range, key) -> Ref(range, listOf(key)) }
                + VARIABLE.ranges(text)
                    .filter { (r, _) -> live(r.startOffset) }
                    .map { (r, n) ->
                        val keys = keysOf(n, r.startOffset)
                        Ref(r, keys)
                    }
                + ASSIGNMENT
                    .findAll(text)
                    .filter { live(it.range.first) && QUERY_FLAG.containsMatchIn(it.groupValues[1]) }
                    .mapNotNull { it.groups[2] }
                    .map {
                        val keys = keysOf(it.value, it.range.first)
                        Ref(range(0, it.range), keys)
                    }
                + COMMAND_WORD
                    .ranges(text)
                    .filter { (r, n) -> live(r.startOffset) && n !in KEYWORDS }
                    .map { (r, n) -> Ref(r, listOf(LinkKey("fn:$n"))) }
            )
            val paths = SOURCE
                .ranges(text)
                .filter { (r, _) -> live(r.startOffset) }
                .map { (r, p) -> PathLink(r, LinkPath(p)) }
            return Links(
                decls.toList(),
                refs.toList(),
                paths.toList(),
            )
        }

        /** The file, what it sources, then the other fish files: one definition is enough, the nearest wins. */
        override fun resolve(
            file: PsiFile,
            ref: Ref,
        ): List<PsiElement>? {
            val manager = PsiManager.getInstance(file.project)
            val project by lazy { Fmt.projectFiles(file.project, Fish).mapNotNull(manager::findFile) }
            val autoloaded = ref
                .keys
                .filter { it.kind == "fn" }
                .map { "${it.name}.fish" }
            // a tier is listed only when the ones before it declare nothing: most names are found in the file
            val tiers = sequenceOf(
                { listOf(file) },
                { Fmt.scope(file) },
                { project.filter { it.name in autoloaded } },
                { project },
            )
            return ref
                .keys
                .firstNotNullOfOrNull { key ->
                    tiers
                        .map { tier ->
                            val files = tier()
                            Fmt.declarations(files, Fish, key)
                        }
                        .firstOrNull { it.isNotEmpty() }
                }
                .orEmpty()
        }

        /** `~/…` is the home folder. */
        override fun resolvePath(
            file: PsiFile,
            path: LinkPath,
        ): PsiFileSystemItem? {
            if (!path.value.startsWith("~/")) return super.resolvePath(file, path)
            val absolute = System.getProperty("user.home") + path.value.removePrefix("~")
            val target = LocalFileSystem
                .getInstance()
                .findFileByPath(absolute)
                ?: return null
            return PsiManager
                .getInstance(file.project)
                .findItem(target)
        }
    }

    private fun depthChange(word: String): Int {
        return if (word == "end") -1 else 1
    }

    /** From `function` to its `end`, counting the blocks opened in between. */
    private fun functionRanges(
        text: CharSequence,
        live: (Int) -> Boolean,
    ): List<IntRange> {
        val words = BLOCK_WORD
            .findAll(text)
            .mapNotNull { it.groups[1] }
            .filter { live(it.range.first) }
            .toList()
        return words
            .indices
            .filter { words[it].value == "function" }
            .mapNotNull { start ->
                val close = (start until words.size)
                    .asSequence()
                    .runningFold(
                        0,
                    ) { depth, index -> depth + depthChange(words[index].value) }
                    .drop(1)
                    .indexOfFirst { it == 0 }
                words
                    .getOrNull(start + close)
                    ?.takeIf { close >= 0 }
                    ?.let { words[start].range.first..it.range.last }
            }
    }
}
