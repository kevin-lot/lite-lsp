package me.kevinlot.lite.kotlin.psi

object KtNames {
    /** The compiler takes each name that a lowercase letter of ASCII does not start: `get_id` too. */
    private val ACCESSOR = Regex("(get|is|set)([^a-z\\d].*)")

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

    /** The getter that Kotlin compiles for [property]: `getName` for `name`, `isOpen` for `isOpen`. */
    fun getterOf(property: String): String {
        val isGetter = ACCESSOR.matches(property) && property.startsWith("is")
        return if (isGetter) property else "get" + property.replaceFirstChar { it.uppercaseChar() }
    }

    /**
     * The property that Kotlin reads for a Java accessor: `getName` and `setName` -> `name`, `isOpen` -> `isOpen`. The
     * capitals at the start are one word: `getURL` -> `url`, `getURLPath` -> `urlPath`.
     */
    fun propertyOf(accessor: String): String? {
        val match = ACCESSOR.matchEntire(accessor) ?: return null
        val (prefix, name) = match.destructured
        return if (prefix == "is") accessor else decapitalized(name)
    }

    /** [name] as the code writes it. */
    fun written(name: String): String {
        return if (name in KEYWORDS) "`$name`" else name
    }

    /** The last capital of the first word starts the next one, unless it is alone or ends [name]. */
    private fun decapitalized(name: String): String {
        val capitals = name
            .takeWhile { it in 'A'..'Z' }
            .length
        val word = if (capitals < 2 || capitals == name.length) capitals else capitals - 1
        return name
            .take(word)
            .lowercase() + name.drop(word)
    }
}
