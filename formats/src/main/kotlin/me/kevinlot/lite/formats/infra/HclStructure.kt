package me.kevinlot.lite.formats.infra

private const val NAME = """[A-Za-z_][\w-]*"""

private val ATTRIBUTE = Regex(
    """^[ \t]*($NAME)[ \t]*=(?![=>])""",
    RegexOption.MULTILINE,
)

// The labels are possessive: a header of 5 000 labels overflowed the stack. A label given back is not a `{`, so it
// changes no match.
private val BLOCK_HEADER = Regex(
    """^[ \t]*($NAME)((?:[ \t]+(?:"[^"\n]*"|$NAME))*+)[ \t]*\{""",
    RegexOption.MULTILINE,
)
private val DYNAMIC = Regex(
    """^[ \t]*dynamic[ \t]+"($NAME)"[ \t]*\{""",
    RegexOption.MULTILINE,
)
private val FOR = Regex("""[\[{]\s*for\s+($NAME)(?:\s*,\s*($NAME))?\s+in\b""")

// A name that is read: not after a `.`, and not the key of `name = …`.
private val IDENTIFIER = Regex("""(?<![\w.-])([A-Za-z_][\w-]*+)(?![ \t]*=(?![=>]))""")
private val ITERATOR = Regex("""iterator[ \t]*=[ \t]*($NAME)""")
private val KEY = Regex(
    """(?:^|[{,])[ \t]*($NAME)[ \t]*=(?![=>])""",
    RegexOption.MULTILINE,
)
private val LABEL = Regex(""""([^"\n]*)"|($NAME)""")
private val OBJECT_VALUE = Regex("""$NAME[ \t]*=[ \t]*(?:object\([ \t]*)?\{""")

data class HclAttribute(
    val name: String,
    val offset: Int,
)

// `body` runs from `{` to its `}`.
data class HclBlock(
    val body: IntRange,
    val labels: List<HclLabel>,
    val type: String,
    val typeOffset: Int,
)

// A name that exists in `scope` only: the variable of a `for`, the iterator of a `dynamic` block.
data class HclIterator(
    val name: String,
    val offset: Int,
    val scope: IntRange,
)

data class HclIteratorUse(
    val offset: Int,
    val iterator: HclIterator,
)

data class HclLabel(
    val offset: Int,
    val text: String,
)

class HclFile(
    val text: CharSequence,
) {
    val mask: BooleanArray = hclCodeMask(text)
    private val depths: IntArray = IntArray(text.length + 1).also { depths ->
        text
            .indices
            .forEach { at -> depths[at + 1] = depths[at] + (delta(text[at]).takeIf { mask[at] } ?: 0) }
    }
    val blocks: List<HclBlock> = topLevelBlocks()

    fun attributes(range: IntRange): List<HclAttribute> {
        val base = depthAt(range.first)
        return ATTRIBUTE
            .findAll(text, range.first)
            .mapNotNull { it.groups[1] }
            .takeWhile { it.range.first <= range.last }
            .filter { mask[it.range.first] && depthAt(it.range.first) == base }
            .map { HclAttribute(name = it.value, offset = it.range.first) }
            .toList()
    }

    fun blockAt(offset: Int): HclBlock? {
        return blocks.firstOrNull { offset in it.typeOffset..it.body.last }
    }

    // The keys of the object an attribute holds, an `object({ … })` type included: `inputs = { a = 1 }` gives `a`.
    fun entries(attribute: HclAttribute): List<HclAttribute> {
        return OBJECT_VALUE
            .matchAt(text, attribute.offset)
            ?.let { keys(it.range.last) }
            .orEmpty()
    }

    fun iterators(): List<HclIterator> {
        val loops = FOR
            .findAll(text)
            .filter { mask[it.range.first] }
            .flatMap { match ->
                val scope = match.range.first..closing(match.range.first)
                match
                    .groups
                    .drop(1)
                    .filterNotNull()
                    .map { HclIterator(
                        name = it.value,
                        offset = it.range.first,
                        scope = scope,
                    ) }
            }
        val dynamics = DYNAMIC
            .findAll(text)
            .filter { mask[it.range.last] }
            .mapNotNull { match ->
                val body = match.range.last..closing(match.range.last)
                val renamed = attributes(body.first + 1..body.last)
                    .firstOrNull { it.name == "iterator" }
                    ?.let { ITERATOR.matchAt(text, it.offset) }
                (renamed ?: match)
                    .groups[1]
                    ?.let { HclIterator(
                        name = it.value,
                        offset = it.range.first,
                        scope = body,
                    ) }
            }
        return (loops + dynamics).toList()
    }

    // Where each iterator is read, with the innermost one of that name around the place.
    fun iteratorUses(): List<HclIteratorUse> {
        val iterators = iterators()
        if (iterators.isEmpty()) return emptyList()
        val byName = iterators.groupBy { it.name }
        val declared = iterators.mapTo(HashSet()) { it.offset }
        return IDENTIFIER
            .findAll(text)
            .mapNotNull { it.groups[1] }
            .filter { mask[it.range.first] && it.range.first !in declared }
            .mapNotNull { use ->
                val around = byName[use.value]
                    .orEmpty()
                    .filter { use.range.first in it.scope }
                around
                    .minByOrNull { it.scope.last - it.scope.first }
                    ?.let { HclIteratorUse(use.range.first, it) }
            }
            .toList()
    }

    // The keys between the brace at `open` and its closing one, also when they share a line: `{ a = 1, b = 2 }`.
    fun keys(open: Int): List<HclAttribute> {
        val close = closing(open)
        return KEY
            .findAll(text, open)
            .mapNotNull { it.groups[1] }
            .takeWhile { it.range.first < close }
            .filter { mask[it.range.first] && depthAt(it.range.first) == depthAt(open) + 1 }
            .map { HclAttribute(name = it.value, offset = it.range.first) }
            .toList()
    }

    fun stringValue(
        block: HclBlock,
        name: String,
    ): String? {
        val attribute = attributes(block.body.first + 1..block.body.last).firstOrNull { it.name == name } ?: return null
        val end = lineEnd(attribute.offset, text)
        return text
            .subSequence(attribute.offset, end)
            .toString()
            .substringAfter('=')
            .trim()
    }

    private fun closing(open: Int): Int {
        return (open until text.length)
            .asSequence()
            .filter { mask[it] && text[it] in "{}[]()" }
            .runningFold(
                Depth(-1, 0),
            ) { (_, depth), at -> Depth(at, depth + delta(text[at])) }
            .drop(1)
            .firstOrNull { it.depth == 0 }
            ?.offset
            ?: (text.length - 1)
    }

    private fun delta(char: Char): Int {
        return when (char) {
            '{',
            '[',
            '(' -> 1
            '}',
            ']',
            ')' -> -1
            else -> 0
        }
    }

    private fun depthAt(offset: Int): Int {
        return depths[offset]
    }

    private fun topLevelBlocks(): List<HclBlock> {
        return buildList {
            BLOCK_HEADER
                .findAll(text)
                .forEach { match ->
                    val type = match
                        .groups[1]
                        ?.takeIf { mask[it.range.first] }
                        ?: return@forEach
                    if (lastOrNull()?.let { type.range.first <= it.body.last } == true) return@forEach
                    val labels = match
                        .groups[2]
                        ?.let { group ->
                            LABEL
                                .findAll(group.value)
                                .mapNotNull { label ->
                                    (label.groups[1] ?: label.groups[2])?.let { HclLabel(
                                        offset = group.range.first + it.range.first,
                                        text = it.value,
                                    ) }
                                }
                                .toList()
                        }
                        .orEmpty()
                    add(HclBlock(
                        body = match.range.last..closing(match.range.last),
                        labels = labels,
                        type = type.value,
                        typeOffset = type.range.first,
                    ))
                }
        }
    }

    // How many brackets are open after the character at `offset`.
    private data class Depth(
        val offset: Int,
        val depth: Int,
    )
}
