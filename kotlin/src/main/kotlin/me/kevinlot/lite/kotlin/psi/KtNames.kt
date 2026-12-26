package me.kevinlot.lite.kotlin.psi

object KtNames {
    /** Hard keywords: need backticks to be used as names. */
    val KEYWORDS = setOf(
        "as",
        "break",
        "class",
        "continue",
        "do",
        "else",
        "false",
        "for",
        "fun",
        "if",
        "in",
        "interface",
        "is",
        "null",
        "object",
        "package",
        "return",
        "super",
        "this",
        "throw",
        "true",
        "try",
        "typealias",
        "typeof",
        "val",
        "var",
        "when",
        "while",
    )

    /** [name] as the code writes it. */
    fun written(name: String): String = if (name in KEYWORDS) "`$name`" else name
}
