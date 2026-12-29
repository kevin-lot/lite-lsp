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

    /**
     * The property that Kotlin reads for a Java accessor: `getName` and `setName` -> `name`, `isOpen` -> `isOpen`. The capitals at the
     * start are one word: `getURL` -> `url`, `getURLPath` -> `urlPath`.
     */
    fun propertyOf(accessor: String): String? {
        if (accessor.startsWith("is") && accessor.getOrNull(2)?.isUpperCase() == true) return accessor
        return ACCESSOR
            .matchEntire(accessor)
            ?.let { decapitalized(it.groupValues[1]) }
    }

    /** [name] as the code writes it. */
    fun written(name: String): String = if (name in KEYWORDS) "`$name`" else name

    /** The last capital of the first word starts the next one, unless it is alone or ends [name]. */
    private fun decapitalized(name: String): String {
        val capitals = name
            .takeWhile(Char::isUpperCase)
            .length
        val word = if (capitals == 1 || capitals == name.length) capitals else capitals - 1
        return name
            .take(word)
            .lowercase() + name.drop(word)
    }
}
