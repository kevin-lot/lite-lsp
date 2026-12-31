package me.kevinlot.lite.formats

import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.LiteText
import me.kevinlot.lite.core.Outcome
import me.kevinlot.lite.formats.config.Yaml

/*
 * JSON references (`$ref`) of OpenAPI, Swagger, AsyncAPI and JSON Schema: `#/a/b`, `x.yaml#/Error`, `./pet.yaml`,
 * `Pet`. The targets are keys of YAML files, or of JSON files through [PointerTargets] and the JSON plugin.
 */

/** Finds the element a JSON pointer (`/a/b`, escaped segments) designates in a file of another language. */
interface PointerTargets {
    fun find(
        file: PsiFile,
        pointer: JsonPointer,
    ): PsiElement?
}

/** A key of a YAML mapping, and the JSON [pointer] to it. */
data class YamlKey(
    val range: TextRange,
    val pointer: JsonPointer,
)

object Pointers {
    val EP: ExtensionPointName<PointerTargets> = ExtensionPointName.create("me.kevinlot.lite.pointerTargets")

    private val FILE = Regex(
        """\.(?:ya?ml|json)$""",
        RegexOption.IGNORE_CASE,
    )

    /** Where Swagger 1.2 models, Swagger 2.0 definitions and OpenAPI 3 schemas live (for a bare `Pet`). */
    private val BARE = listOf(
        "/components/schemas",
        "/definitions",
        "/models",
    ).map(::JsonPointer)

    private val REF = Regex(
        """(?:^|[\s{,])['"]?(?:\${'$'}ref|operationRef)['"]?[ \t]*:[ \t]*"""
        + """(?:'([^'\n]*)'|"([^"\n]*)"|((?:[^\s'"#,{}\[\]]|\{[^}\s]*})[^\s,{}\[\]]*+(?:\{[^}\s]*}[^\s,{}\[\]]*+)*+))""",
        RegexOption.MULTILINE,
    )

    /** Any quoted value that is a pointer (`mapping: { dog: '#/components/schemas/Dog' }`). */
    private val POINTER_VALUE =
        Regex(""":[ \t]*(?:'((?:[\w./-]+\.(?:ya?ml|json))?#/[^'\n]*)'|"((?:[\w./-]+\.(?:ya?ml|json))?#/[^"\n]*)")""")

    // possessive: a repeated group takes one stack frame per turn, and a long line overflowed the stack
    private val BLOCK_SCALAR = Regex("""^(?:&\S+\s+|!\S+\s+)*+[|>][-+0-9]*(?:\s+#.*)?$""")

    private val KEY = Regex(
        """^("[^"\\]*+(?:\\.[^"\\]*+)*+"|'[^']*+(?:''[^']*+)*+'|[^\s#'"{\[\]},&*!|>%@`-][^:#\n]*?|-[^\s:#][^:#\n]*?)[ \t]*:(?=\s|$)""",
    )

    private val NO_VALUE = Regex("""^(?:&\S+|!\S+)(?:\s+#.*)?$""")

    fun escape(segment: String): String {
        return segment
            .replace("~", "~0")
            .replace("/", "~1")
    }

    fun find(
        file: PsiFile,
        pointer: JsonPointer,
    ): PsiElement? {
        if (file is FmtFile && file.format == Yaml) {
            val decl = Fmt
                .links(file)
                .declared(LinkKey.of(pointer))
                .firstOrNull()
                ?: return null
            return file.elementOf(decl)
        }
        return EP
            .extensionList
            .firstNotNullOfOrNull { it.find(file, pointer) }
    }

    /** What a rename of the target replaces in a reference [value]: its last pointer segment, else its file name. */
    fun nameRange(value: String): IntRange {
        val hash = value.indexOf('#')
        if (hash >= 0 && value.length > hash + 1) {
            val slash = value.lastIndexOf('/')
            val start = maxOf(slash, hash) + 1
            return start until value.length
        }
        val path = value.substringBefore('#')
        return (path.lastIndexOf('/') + 1) until path.length
    }

    /** Targets of a reference [value] written in [from]. */
    fun resolve(
        from: PsiFile,
        value: String,
        linker: Linker,
    ): List<PsiElement> {
        val hash = value.indexOf('#')
        val path = value.substringBefore('#')
        val pointer = value
            .takeIf { hash >= 0 }
            ?.substring(hash + 1)
            ?.let(::decode)
        if (hash < 0 && '/' !in value && !FILE.containsMatchIn(value)) {
            return BARE
                .firstNotNullOfOrNull { find(from, it.child(value)) }
                ?.let(::listOf)
                .orEmpty()
        }
        val file = from.takeIf { path.isEmpty() }
            ?: linker.resolvePath(from, LinkPath(path)) as? PsiFile
            ?: return emptyList()
        if (pointer.isNullOrEmpty() || pointer == "/") return listOf(file)
        val found = find(
            file,
            JsonPointer("/" + pointer.removePrefix("/")),
        )
        return listOfNotNull(found)
    }

    /** A YAML linker part: every key is a target, every `$ref` a reference. */
    fun resolveYaml(
        file: PsiFile,
        ref: Ref,
        linker: Linker,
    ): List<PsiElement>? {
        val key = ref
            .keys
            .singleOrNull()
            ?.takeIf { it.kind == "ref" }
            ?: return null
        return resolve(file, key.name, linker)
    }

    fun unescape(segment: String): String {
        return segment
            .replace("~1", "/")
            .replace("~0", "~")
    }

    /** Block-mapping keys of a YAML text with their JSON pointer (`/paths/~1pets/get`, `/tags/0/name`). */
    fun yamlKeys(text: CharSequence): List<YamlKey> {
        class Frame(
            val indent: Int,
            val path: JsonPointer,
            val item: Boolean,
        )
        val out = mutableListOf<YamlKey>()
        val stack = ArrayDeque<Frame>()
        val counters = HashMap<JsonPointer, Int>()
        var blockIndent = -1 // inside a `|` / `>` scalar: lines indented deeper than this
        var offset = 0
        for (line in text.split('\n')) {
            val lineStart = offset
            offset += line.length + 1
            var col = line.indexOfFirst { it != ' ' }
            if (col < 0 || line[col] == '#') continue
            if (blockIndent >= 0 && col > blockIndent) continue
            blockIndent = -1
            if (col == 0 && (line.startsWith("---") || line.startsWith("..."))) {
                stack.clear()
                counters.clear()
                continue
            }
            var rest = line.substring(col)
            // `- ` items (possibly nested: `- - a`)
            while (rest == "-" || rest.startsWith("- ")) {
                while (
                    stack.isNotEmpty()
                    && (stack.last().indent > col || (stack.last().indent == col && stack.last().item))
                ) {
                    stack.removeLast()
                }
                val parent = stack
                    .lastOrNull()
                    ?.path
                    ?: JsonPointer.ROOT
                val index = counters.getOrDefault(parent, 0)
                counters[parent] = index + 1
                stack.addLast(Frame(
                    col,
                    parent.child(index.toString()),
                    true,
                ))
                val skip = rest
                    .drop(1)
                    .indexOfFirst { it != ' ' }
                    .takeIf { it >= 0 }
                    ?.plus(1)
                    ?: rest.length
                col += skip
                val skipped = minOf(skip, rest.length)
                rest = rest.substring(skipped)
            }
            if (rest.isEmpty() || rest.startsWith("#")) continue
            val m = KEY.find(rest) ?: continue
            val raw = m.group(1)
            while (
                stack.isNotEmpty()
                && stack.last().indent >= col
                && !(stack.last().item && stack.last().indent < col)
            ) {
                stack.removeLast()
            }
            val name = when {
                raw.value.startsWith("\"") -> raw.value.removeSurrounding("\"").replace("\\\"", "\"")
                raw.value.startsWith("'") -> raw.value.removeSurrounding("'").replace("''", "'")
                else -> raw.value
            }
            val quoted = raw.value.length != name.length && (raw.value.startsWith("\"") || raw.value.startsWith("'"))
            val nameStart = lineStart + col + raw.range.first + (1.takeIf { quoted } ?: 0)
            val path = (stack.lastOrNull()?.path ?: JsonPointer.ROOT).child(name)
            out += YamlKey(
                TextRange(nameStart, nameStart + name.length),
                path,
            )
            val value = rest
                .substring(m.range.last + 1)
                .trim()
            when {
                value.isEmpty() || value.startsWith("#") || NO_VALUE.matches(value) -> stack.addLast(Frame(
                    col,
                    path,
                    false,
                ))
                BLOCK_SCALAR.matches(value) -> blockIndent = col
            }
        }
        return out
    }

    fun yamlRefs(text: CharSequence): List<Ref> {
        val out = linkedMapOf<Int, Ref>()
        for (m in REF.findAll(text) + POINTER_VALUE.findAll(text)) {
            val g = m
                .groups
                .drop(1)
                .firstOrNull { it != null }
                ?: continue
            if (g.value.isEmpty()) continue
            val start = g.range.first
            val name = nameRange(g.value)
            out.putIfAbsent(
                start,
                Ref(
                    TextRange(start, g.range.last + 1),
                    listOf(LinkKey("ref:${g.value}")),
                    range(start, name),
                ),
            )
        }
        return out
            .values
            .toList()
    }

    private fun decode(s: String): String {
        if ('%' !in s) return s
        return when (val decoded = LiteText.decode(s)) {
            is Outcome.Err -> s
            is Outcome.Ok -> decoded.value
        }
    }
}
