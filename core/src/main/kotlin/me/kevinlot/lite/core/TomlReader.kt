package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange

sealed class TomlValue {
    /** The text of the value, or the texts of an array, also those of its arrays. */
    fun texts(): List<Text> {
        return when (this) {
            is Array -> items.flatMap { it.texts() }
            is Text -> listOf(this)
            else -> emptyList()
        }
    }

    class Array(
        val items: List<TomlValue>,
    ) : TomlValue()

    class Scalar(
        val text: String,
    ) : TomlValue()

    class Table(
        val entries: List<TomlEntry>,
    ) : TomlValue()

    class Text(
        val range: TextRange,
        val text: String,
    ) : TomlValue()
}

/** A key of a path (`a."b.c"` has two), without its quotes. */
data class TomlKey(
    val name: String,
    val range: TextRange,
)

/**
 * A value with its path: the whole one (table header, dotted key and inline tables) out of the reader, that of the key
 * in a table.
 */
class TomlEntry(
    val path: List<TomlKey>,
    val value: TomlValue,
) {
    val names: List<String> = path.map { it.name }
}

/** Reads the tables and keys of a TOML text; what it cannot read is skipped up to the end of the line. */
class TomlReader(
    private val text: CharSequence,
) {
    private companion object {
        /** The arrays and inline tables that can hold each other: with no limit, a hostile file overflows the stack. */
        const val MAX_DEPTH = 200
    }

    private var at = 0
    private var depth = 0

    fun entries(): List<TomlEntry> {
        val out = mutableListOf<TomlEntry>()
        var table = emptyList<TomlKey>()
        while (true) {
            blank()
            if (at >= text.length) return out
            val start = at
            when {
                text[at] == '[' -> table = header()
                else -> entry()?.let { flatten(table + it.path, it.value, out) }
            }
            if (at == start) line()
        }
    }

    private fun array(): TomlValue {
        at++
        val items = mutableListOf<TomlValue>()
        while (true) {
            separators()
            if (at >= text.length) return TomlValue.Array(items)
            if (text[at] == ']') {
                at++
                return TomlValue.Array(items)
            }
            val start = at
            items += value()
            if (at == start) at++
        }
    }

    /** Skips the blanks, and the byte order mark that can start a file. */
    private fun blank() {
        skip(" \t\r\n\uFEFF")
    }

    private fun entry(): TomlEntry? {
        val keys = keys().ifEmpty { return null }
        spaces()
        if (text.getOrNull(at) != '=') return null
        at++
        spaces()
        return TomlEntry(keys, value())
    }

    private fun flatten(
        path: List<TomlKey>,
        value: TomlValue,
        out: MutableList<TomlEntry>,
    ) {
        if (value !is TomlValue.Table) {
            out += TomlEntry(path, value)
            return
        }
        if (value.entries.isEmpty()) out += TomlEntry(path, value)
        value
            .entries
            .forEach { flatten(path + it.path, it.value, out) }
    }

    private fun header(): List<TomlKey> {
        while (at < text.length && text[at] == '[') at++
        val keys = keys()
        line()
        return keys
    }

    private fun key(): TomlKey? {
        val start = at
        val quote = text
            .getOrNull(at)
            ?.takeIf { it == '"' || it == '\'' }
        if (quote != null) {
            val end = (at + 1 until text.length)
                .firstOrNull { text[it] == quote || text[it] == '\n' }
                ?.takeIf { text[it] == quote }
                ?: return null
            at = end + 1
            val quoted = text.substring(start + 1, end)
            return TomlKey(quoted, TextRange(start + 1, end))
        }
        while (at < text.length && (text[at].isLetterOrDigit() || text[at] == '_' || text[at] == '-')) at++
        val bare = text.substring(start, at)
        return TomlKey(bare, TextRange(start, at)).takeIf { at > start }
    }

    private fun keys(): List<TomlKey> {
        val out = mutableListOf<TomlKey>()
        while (true) {
            spaces()
            out += key() ?: return out
            spaces()
            if (text.getOrNull(at) != '.') return out
            at++
        }
    }

    private fun line() {
        while (at < text.length && text[at] != '\n') at++
    }

    private fun scalar(): TomlValue {
        val start = at
        while (at < text.length && text[at] !in ",]}\n#") at++
        val scalar = text
            .substring(start, at)
            .trim()
        return TomlValue.Scalar(scalar)
    }

    private fun separators() {
        skip(" \t\r\n,")
    }

    private fun skip(chars: String) {
        while (at < text.length) {
            when {
                text[at] == '#' -> line()
                text[at] in chars -> at++
                else -> return
            }
        }
    }

    private fun spaces() {
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
    }

    private fun string(quote: Char): TomlValue {
        val long = "$quote$quote$quote"
        val start = at
        if (text.startsWith(long, at)) {
            val end = text
                .indexOf(long, at + 3)
                .takeIf { it >= 0 }
                ?: text.length
            at = (end + 3).coerceAtMost(text.length)
            val multiline = text.substring(start + 3, end)
            return TomlValue.Text(TextRange(start + 3, end), multiline)
        }
        var end = at + 1
        while (end < text.length && text[end] != quote && text[end] != '\n') {
            end += 1 + (1.takeIf { quote == '"' && text[end] == '\\' } ?: 0)
        }
        end = end.coerceAtMost(text.length)
        at = (end + 1).coerceAtMost(text.length)
        val string = text.substring(start + 1, end)
        return TomlValue.Text(TextRange(start + 1, end), string)
    }

    private fun table(): TomlValue {
        at++
        val entries = mutableListOf<TomlEntry>()
        while (true) {
            separators()
            if (at >= text.length) return TomlValue.Table(entries)
            if (text[at] == '}') {
                at++
                return TomlValue.Table(entries)
            }
            val start = at
            entry()?.let { entries += it }
            if (at == start) at++
        }
    }

    private fun value(): TomlValue {
        val c = text.getOrNull(at) ?: return TomlValue.Scalar("")
        if (depth == MAX_DEPTH) return TomlValue.Scalar("")
        depth++
        val value = when {
            c == '"' || c == '\'' -> string(c)
            c == '[' -> array()
            c == '{' -> table()
            else -> scalar()
        }
        depth--
        return value
    }
}
