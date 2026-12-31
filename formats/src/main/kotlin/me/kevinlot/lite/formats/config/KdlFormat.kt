package me.kevinlot.lite.formats.config

import me.kevinlot.lite.core.BlockComment
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.Format
import me.kevinlot.lite.formats.FormatId
import me.kevinlot.lite.formats.R
import me.kevinlot.lite.formats.Rule

object Kdl : Format(
    FormatId("Kdl"),
    "KDL",
    "kdl",
) {
    private const val NAME = """[^\s{}()\[\]=;"#/\\]"""

    override val lineComment = "//"
    override val blockComment = BlockComment("/*", "*/")

    override val rules = listOf(
        Rule(R.SLASH, Cat.COMMENT),
        Rule(R.BLOCK, Cat.COMMENT),
        Rule("""/-""", Cat.COMMENT),
        Rule(
            """"{3}[\s\S]*?(?:"{3}|\z)""",
            Cat.STRING,
        ),
        // starts only once in a run of `#`: else each offset reads the run
        Rule(
            """(?<!#)r?(#++)"[\s\S]*?"\1""",
            Cat.STRING,
        ),
        Rule(R.DQ, Cat.STRING),
        Rule(
            """#(?:true|false|null|inf|-inf|nan)\b|\b(?:true|false|null)\b""",
            Cat.CONSTANT,
        ),
        // stops at the next `(`: else each offset of `((((…` reads the line
        Rule("""\([^()\n]*\)""", Cat.TYPE),
        // start only at the start of a run: a run that fails at each of its offsets is quadratic
        Rule(
            """(?<!$NAME)$NAME+(?=[ \t]*=)""",
            Cat.ATTRIBUTE,
        ),
        Rule(R.NUMBER, Cat.NUMBER),
        Rule("""$NAME+""", Cat.KEY, lineStart = true),
        Rule(
            """$NAME(?<=[{;][ \t]{0,20}.)$NAME*""",
            Cat.KEY,
        ),
    )
}
