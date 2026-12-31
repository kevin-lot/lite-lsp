package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange

/** The messages of an `.arb` file of Flutter: the top-level keys of its JSON. `@key` holds the description of `key`. */
class ArbMessages(
    text: CharSequence,
) {
    private companion object {
        // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
        val TOKEN = Regex(""""([^"\\\n]*+(?:\\.[^"\\\n]*+)*+)"(\s*:)?|[{}\[\]]""")
    }

    /** The top-level keys, without `@@locale` and the others that describe the file. */
    private val keys = topLevel(text).filter { it.text.isNotEmpty() && !it.text.startsWith("@@") }

    /** The names of the messages that an `@key` describes, without the `@`. */
    val described: List<TextSpan>
        get() {
            return keys
                .filter { it.text.startsWith("@") }
                .map { TextSpan(
                    TextRange(
                        it.range.startOffset + 1,
                        it.range.endOffset,
                    ),
                    it.text.drop(1),
                ) }
                .filter { it.text.isNotEmpty() }
        }

    val messages: List<TextSpan>
        get() {
            return keys.filter { !it.text.startsWith("@") }
        }

    private fun topLevel(text: CharSequence): List<TextSpan> {
        val tokens = TOKEN
            .findAll(text)
            .toList()
        val depths = tokens.runningFold(
            0,
        ) { depth, token ->
            when (token.value) {
                "{",
                "[" -> depth + 1
                "}",
                "]" -> depth - 1
                else -> depth
            }
        }
        return tokens
            .zip(depths)
            .filter { (token, depth) -> depth == 1 && token.groups[2] != null }
            .mapNotNull { (token, _) -> token.groups[1] }
            .map { TextSpan(
                TextRange(it.range.first, it.range.last + 1),
                it.value,
            ) }
    }
}
