package me.kevinlot.lite.formats.diagram

import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.Rule
import me.kevinlot.lite.formats.range

/**
 * Mermaid: in flowchart, sequence, state, class and ER diagrams, a name → its first line; `:::name` → its `classDef`.
 * The other diagram types get colors only: their lines are text, not names.
 */
object Mermaid : Format(
    FormatId("Mermaid"),
    "Mermaid",
    "mermaid",
) {
    private const val ARROW = """(?:<\|?|[ox*](?=[-=.])|[|}][o|]?)?(?:[-=.~]{2,}|-(?=[>x)]))(?:\|?>{1,2}|[o|]?[|{]|[ox*](?!\w)|\))?"""

    // Possessive groups: a repeated group takes one stack frame per turn, and `a-a-a-…` overflowed the stack.
    // A part after `-` starts with a letter, so no match needs a part given back.
    private const val NAME = """[\p{L}_][\p{L}\p{N}_]*+(?:-[\p{L}\p{N}_]++)*+"""

    override val lineComment = "%%"
    override val nameCategories = setOf(Cat.WORD)
    private val DIAGRAMS = listOf(
        "C4Component",
        "C4Container",
        "C4Context",
        "C4Deployment",
        "C4Dynamic",
        "architecture-beta",
        "block-beta",
        "classDiagram",
        "classDiagram-v2",
        "erDiagram",
        "flowchart",
        "gantt",
        "gitGraph",
        "graph",
        "journey",
        "kanban",
        "mindmap",
        "packet-beta",
        "pie",
        "quadrantChart",
        "requirementDiagram",
        "sankey-beta",
        "sequenceDiagram",
        "stateDiagram",
        "stateDiagram-v2",
        "timeline",
        "xychart-beta",
        "zenuml",
    )

    private val KEYWORDS = listOf(
        "Note",
        "accDescr",
        "accTitle",
        "activate",
        "actor",
        "alt",
        "and",
        "as",
        "autonumber",
        "box",
        "break",
        "class",
        "classDef",
        "click",
        "critical",
        "deactivate",
        "direction",
        "else",
        "end",
        "left",
        "linkStyle",
        "loop",
        "namespace",
        "note",
        "of",
        "opt",
        "option",
        "over",
        "par",
        "participant",
        "rect",
        "right",
        "section",
        "state",
        "style",
        "subgraph",
        "title",
    )
    private val DIRECTIONS = setOf("BT", "LR", "RL", "TB", "TD")

    /** The diagram types whose identifiers name things; a `{ … }` block holds other names in a state diagram only. */
    private val LINKED = setOf(
        "classDiagram",
        "classDiagram-v2",
        "erDiagram",
        "flowchart",
        "graph",
        "sequenceDiagram",
        "stateDiagram",
        "stateDiagram-v2",
    )
    private val COLON_STARTS_TEXT = LINKED - setOf("flowchart", "graph")
    private val BLOCK_HOLDS_TEXT = setOf(
        "classDiagram",
        "classDiagram-v2",
        "erDiagram",
    )

    private val STYLED = setOf(
        "flowchart",
        "graph",
        "stateDiagram",
        "stateDiagram-v2",
    )

    private val ARROWS = Regex(ARROW)
    private val BLOCK = Regex("""\{[^{}]*}""")
    private val CLASS_DEF = Regex("""(?m)^[ \t]*classDef[ \t]+($NAME(?:[ \t]*+,[ \t]*+$NAME)*+)[^\n]*""")
    private val CLASS_LIST = Regex("""(?m)^[ \t]*class[ \t]+[^\n]*?[ \t]($NAME)[ \t]*;?[ \t]*$""")
    private val CLASS_SUFFIX = Regex(""":::($NAME)""")
    private val COLON_TEXT = Regex("""(?<!:):(?!::)[^\n]*""")
    private val COMMENT = Regex("""%%[^\n]*""")
    private val FIRST_WORD = Regex("""[A-Za-z][\w-]*""")
    private val FRONT_MATTER = Regex("""\A\s*---[ \t]*\n[\s\S]*?\n---[ \t]*(?:\n|\z)""")

    /** Lines that hold free text after their keyword, or a name followed by text. */
    private val FREE_TEXT = Regex(
        """(?m)^[ \t]*(?:(?:accDescr|accTitle|alt|and|autonumber|box|break|critical|direction|else|linkStyle|loop|opt|option|par|rect"""
        + """|section|title)\b[^\n]*"""
        + """|(?:actor|participant)[ \t]+\S+[ \t]+as\b([^\n]*)|(?:click|style|subgraph)[ \t]+\S+([^\n]*))""",
    )
    private val LABEL = Regex(""""[^"\n]*"|\|[^|\n]*\||\[[^\]\n]*]|\([^)\n]*\)|\{[^{}\n]*}|~[^~\n]*~|<<[^>\n]*>>""")
    private val NOTE_BLOCK = Regex("""(?m)^[ \t]*note\b[^:\n]*\n[\s\S]*?^[ \t]*end note\b""")
    private val WORD = Regex(NAME)

    override val rules = listOf(
        Rule("""%%\{[\s\S]*?(?:}%%|\z)""", Cat.META),
        Rule("""%%[^\n]*""", Cat.COMMENT),
        Rule(R.DQ, Cat.STRING),
        // stops at the next `<<`: else each offset of `<<<<…` reads the line
        Rule("""<<[^<>\n]*>>""", Cat.META),
        Rule(
            """(?:${DIAGRAMS.sortedByDescending { it.length }.joinToString("|")})(?![\w-])""",
            Cat.KEYWORD,
            lineStart = true,
        ),
        Rule(
            """(?<![\w-])(?:${KEYWORDS.sortedByDescending { it.length }.joinToString("|")})(?![\w-])""",
            Cat.KEYWORD,
        ),
        Rule(ARROW, Cat.OPERATOR),
        Rule("""\|[^|\n]+\|""", Cat.STRING),
        Rule("""\d+(?:\.\d+)?(?![\w-])""", Cat.NUMBER),
        Rule(NAME, Cat.WORD),
    )

    override val linker = object : Linker() {
        override fun links(
            text: CharSequence,
            fileName: String,
        ): Links {
            val start = FRONT_MATTER
                .find(text)
                ?.range
                ?.last
                ?.plus(1)
                ?: 0
            val body = text.substring(start)
            val type = COMMENT
                .replace(body, "")
                .lineSequence()
                .firstNotNullOfOrNull { FIRST_WORD.find(it)?.value }
                ?: return Links()
            if (type !in LINKED) return Links()

            val classes = CLASS_DEF
                .findAll(body)
                .mapNotNull { it.groups[1] }
                .flatMap { names -> WORD.findAll(names.value).map { TextSpan(
                    range(start + names.range.first, it.range),
                    it.value,
                ) } }
            val styled = type in STYLED
            val classUses = (
                CLASS_SUFFIX
                    .findAll(body)
                    .mapNotNull { it.groups[1] }
                    .map { TextSpan(range(start, it.range), it.value) }
                + CLASS_LIST.findAll(body).filter { styled }.mapNotNull { it.groups[1] }.map { TextSpan(
                    range(start, it.range),
                    it.value,
                ) }
            )
            val taken = (classes + classUses)
                .map { it.range.startOffset }
                .toSet()

            val live = live(body, type)
            val header = live
                .indexOf(type)
                .takeIf { it >= 0 }
                ?.let { it + type.length }
                ?: 0
            val names = WORD
                .findAll(live, header)
                .filter { it.value !in KEYWORDS && it.value !in DIRECTIONS && start + it.range.first !in taken }
                .map { TextSpan(range(start, it.range), it.value) }
                .toList()
            val firsts = names
                .distinctBy { it.text }
                .toSet()
            return Links(
                decls = (
                    firsts.map { (range, name) -> Decl(range, LinkKey("node:$name")) }
                    + classes.distinctBy { it.text }.map { (range, name) -> Decl(range, LinkKey("class:$name")) }
                ),
                refs = (
                    names.filterNot { it in firsts }.map { (range, name) -> Ref(range, listOf(LinkKey("node:$name"))) }
                    + classUses.map { (range, name) -> Ref(range, listOf(LinkKey("class:$name"))) }
                ),
            )
        }
    }

    /** [body] at the same offsets, with everything that is text and not a name blanked. */
    private fun live(
        body: String,
        type: String,
    ): String {
        val blanked = StringBuilder(body)

        fun blank(range: IntRange) {
            range.forEach { if (blanked[it] != '\n') blanked[it] = ' ' }
        }

        fun blankAll(pattern: Regex) {
            pattern
                .findAll(blanked)
                .toList()
                .forEach { blank(it.range) }
        }

        fun blankGroups(pattern: Regex) {
            pattern
                .findAll(blanked)
                .toList()
                .forEach { match ->
                    val groups = match
                        .groups
                        .drop(1)
                        .filterNotNull()
                    if (groups.isEmpty()) blank(match.range)
                    groups.forEach { blank(it.range) }
                }
        }
        blankAll(COMMENT)
        blankAll(NOTE_BLOCK)
        // first: the `{` of an arrow such as `||--o{` opens no block
        blankAll(ARROWS)
        blankAll(LABEL)
        if (type in BLOCK_HOLDS_TEXT) blankAll(BLOCK)
        blankAll(CLASS_DEF)
        blankAll(CLASS_SUFFIX)
        blankGroups(FREE_TEXT)
        if (type in STYLED) blankGroups(CLASS_LIST)
        if (type in COLON_STARTS_TEXT) blankAll(COLON_TEXT)
        return blanked.toString()
    }
}
