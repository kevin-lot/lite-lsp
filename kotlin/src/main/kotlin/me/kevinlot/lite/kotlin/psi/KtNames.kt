package me.kevinlot.lite.kotlin.psi

object KtNames {
    private val ACCESSOR = Regex("(?:get|set)(\\p{Lu}.*)")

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

    /** The property that Kotlin reads for a Java accessor: `getName` and `setName` -> `name`, `isOpen` -> `isOpen`. */
    fun propertyOf(accessor: String): String? {
        if (accessor.startsWith("is") && accessor.getOrNull(2)?.isUpperCase() == true) return accessor
        return ACCESSOR
            .matchEntire(accessor)
            ?.let { it.groupValues[1].replaceFirstChar(Char::lowercaseChar) }
    }

    /** [name] as the code writes it. */
    fun written(name: String): String = if (name in KEYWORDS) "`$name`" else name
}
