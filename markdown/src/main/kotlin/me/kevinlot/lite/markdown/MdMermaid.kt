/*
 * Mermaid for the preview only: flowchart, sequence, state, class, ER and pie diagrams become a model that MdDiagram.kt
 * paints. What is not understood is skipped. An unknown diagram type gives null, and the preview keeps the code block.
 */

package me.kevinlot.lite.markdown

/** The name that the links of a diagram use for a node: `A` of `A[Start]`. */
@JvmInline
internal value class DiagramNodeId(
    val value: String,
) {
    override fun toString(): String {
        return value
    }
}

internal sealed class Diagram {
    data class Graph(
        val nodes: List<DNode>,
        val edges: List<DEdge>,
        val horizontal: Boolean,
    ) : Diagram()

    data class Pie(
        val title: String,
        val slices: List<Slice>,
    ) : Diagram()

    data class Sequence(
        val actors: List<DNode>,
        val steps: List<Step>,
    ) : Diagram()
}

internal sealed class Step {
    data class Divider(
        val text: String,
    ) : Step()

    data class Message(
        val from: DiagramNodeId,
        val to: DiagramNodeId,
        val text: String,
        val dashed: Boolean,
        val arrow: Boolean,
    ) : Step()

    data class Note(
        val over: List<DiagramNodeId>,
        val text: String,
    ) : Step()
}

internal enum class Shape {
    BOX,
    ROUND,
    CIRCLE,
    DIAMOND,
    POINT,
}

internal data class DEdge(
    val from: DiagramNodeId,
    val to: DiagramNodeId,
    val label: String = "",
    val dashed: Boolean = false,
    val arrow: Boolean = true,
)

internal data class DNode(
    val id: DiagramNodeId,
    val label: String,
    val shape: Shape = Shape.BOX,
)

internal data class Slice(
    val name: String,
    val value: Double,
)

internal object MdMermaid {
    private val BREAK = Regex("""<br\s*/?>|\\n""")
    private val FRONT_MATTER = Regex("""\A\s*---\n[\s\S]*?\n---\n""")
    private val TAG = Regex("<[^>]+>")

    private val FLOW_SKIPPED = Regex("""^(?:subgraph|end|direction|classDef|class|style|linkStyle|click)\b.*""")

    private val FLOW_NODE = Regex(
        """\s*([A-Za-z0-9_][\w.]*)(?::::[\w-]+)?\s*(\(\[.*?]\)|\[\[.*?]]|\[\(.*?\)]|\(\(.*?\)\)|\{\{.*?}}|\[.*?]|\(.*?\)|\{.*?}|>.*?])?(?::::[\w-]+)?""",
    )

    private val FLOW_EDGE = Regex(
        """\s*[<ox]?(?:--\s+([^-|>][^|>]*?)\s*--+|==\s+([^=|>][^|>]*?)\s*==+|-\.\s*([^.|>-][^|>]*?)\s*\.+-|--+|==+|-\.+-)([>ox])?\s*(?:\|([^|]*)\|)?\s*""",
    )

    private val SEQ_BLOCK = Regex("""^(loop|alt|else|opt|par|and|critical|option|break)\b\s*(.*)$""")
    private val SEQ_MESSAGE = Regex("""^(.+?)\s*(--?>>|--?>|--?x|--?\))\s*[+-]?\s*([^:]+?)\s*:\s*(.*)$""")

    private val SEQ_NOTE = Regex("""^[Nn]ote\s+(?:over|left of|right of)\s+([^:]+):\s*(.*)$""")

    private val SEQ_PARTICIPANT = Regex("""^(?:participant|actor)\s+(.+?)(?:\s+as\s+(.+))?$""")

    private val STATE_ALIAS = Regex("""^state\s+"([^"]*)"\s+as\s+([\w.]+).*$""")

    private val STATE_DESCRIPTION = Regex("""^([\w.]+)\s*:\s*(.+)$""")

    private val STATE_NAMED = Regex("""^state\s+([\w.]+).*$""")
    private val STATE_TRANSITION = Regex("""^(\[\*]|[\w.]+)\s*-->\s*(\[\*]|[\w.]+)\s*(?::\s*(.*))?$""")

    private val BLOCK_OPEN = Regex("""^(?:class\s+)?([\w-]+)(?:~[^~]*~)?(?:\s+\[?"[^"]*"]?)?\s*\{$""")
    private val CLASS_MEMBER = Regex("""^([\w-]+)\s*:\s*(.+)$""")

    private val CLASS_NAMED = Regex("""^class\s+([\w-]+).*$""")

    private val CLASS_RELATION = Regex(
        """^([\w-]+)\s*(?:"[^"]*")?\s*(<\|--|--\|>|<\|\.\.|\.\.\|>|\*--|--\*|o--|--o|<--|-->|<\.\.|\.\.>|--|\.\.)\s*(?:"[^"]*")?\s*([\w-]+)\s*(?::\s*(.*))?$""",
    )
    private val ENTITY_RELATION = Regex("""^([\w-]+)\s+[|o}{]{2}(--|\.\.)[|o}{]{2}\s+([\w-]+)\s*(?::\s*(.*))?$""")

    private val PIE_SLICE = Regex("""^"([^"]*)"\s*:\s*([\d.]+)$""")

    fun parse(code: String): Diagram? {
        val lines = code
            .replace(FRONT_MATTER, "")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("%%") }
        val header = lines.firstOrNull() ?: return null
        val body = lines.drop(1)
        val type = header
            .substringBefore(' ')
            .substringBefore('-')
        return when (type) {
            "classDiagram" -> blocks(body, ::classLine)
            "erDiagram" -> blocks(body, ::entityLine)
            "flowchart",
            "graph" -> flow(header, body)
            "pie" -> pie(header, body)
            "sequenceDiagram" -> sequence(body)
            "stateDiagram" -> state(body)
            else -> null
        }
    }

    /** `Name {` … `}` lists the lines of a box; every other line goes to [single]. */
    private fun blocks(
        body: List<String>,
        single: (String, GraphBuilder) -> Unit,
    ): Diagram {
        val builder = GraphBuilder()
        val _ = body.fold(
            null as DiagramNodeId?,
        ) { open, line ->
            if (line == "}") return@fold null
            if (open != null) return@fold open.also { builder.line(it, line) }
            val opened = BLOCK_OPEN
                .find(line)
                ?.let { builder.node(DiagramNodeId(it.groupValues[1])) }
            if (opened == null) single(line, builder)
            opened
        }
        val horizontal = body.any { it.startsWith("direction LR") }
        return builder.build(horizontal = horizontal)
    }

    /** `A --> B & C -->|label| D`: each link joins every node of its left group to every node of its right group. */
    private fun chain(
        statement: String,
        builder: GraphBuilder,
    ) {
        val first = group(statement, 0, builder) ?: return
        val _ = generateSequence(
            first,
        ) { (from, at) ->
                val edge = FLOW_EDGE
                    .matchAt(statement, at)
                    ?.takeIf { it.value.isNotBlank() }
                    ?: return@generateSequence null
                val next = group(statement, edge.range.last + 1, builder) ?: return@generateSequence null
                val written = edge
                    .groupValues
                    .slice(listOf(1, 2, 3, 5))
                    .firstOrNull { it.isNotEmpty() }
                    .orEmpty()
                val label = clean(written)
                val dashed = edge
                    .value
                    .trimStart()
                    .trimStart('<', 'o', 'x')
                    .startsWith("-.")
                from.forEach { a ->
                    next
                        .nodes
                        .forEach { b -> builder.edges += DEdge(
                            a,
                            b,
                            label,
                            dashed,
                            arrow = edge.groupValues[4] == ">",
                        ) }
                }
                next
            }
            .count()
    }

    private fun classLine(
        line: String,
        builder: GraphBuilder,
    ) {
        val relation = CLASS_RELATION.find(line)
        if (relation != null) {
            val (left, op, right, label) = relation.destructured
            val reversed = op.startsWith("<") || op.startsWith("*") || op.startsWith("o")
            val (from, to) = (right to left).takeIf { reversed } ?: (left to right)
            val source = builder.node(DiagramNodeId(from))
            val target = builder.node(DiagramNodeId(to))
            val text = clean(label)
            builder.edges += DEdge(
                source,
                target,
                text,
                arrow = op != "--" && op != "..",
                dashed = ".." in op,
            )
            return
        }
        CLASS_MEMBER
            .find(line)
            ?.let {
                builder.line(
                    DiagramNodeId(it.groupValues[1]),
                    it.groupValues[2],
                )
                return
            }
        CLASS_NAMED
            .find(line)
            ?.let { builder.node(DiagramNodeId(it.groupValues[1])) }
    }

    private fun clean(raw: String): String {
        return raw
            .trim()
            .removeSurrounding("\"")
            .removeSurrounding("`")
            .replace(BREAK, "\n")
            .replace(TAG, "")
            .replace("#quot;", "\"")
            .trim()
    }

    private fun entityLine(
        line: String,
        builder: GraphBuilder,
    ) {
        val relation = ENTITY_RELATION.find(line) ?: return
        val (left, op, right, label) = relation.destructured
        val source = builder.node(DiagramNodeId(left))
        val target = builder.node(DiagramNodeId(right))
        val text = clean(label)
        builder.edges += DEdge(
            source,
            target,
            text,
            arrow = false,
            dashed = op == "..",
        )
    }

    private fun flow(
        header: String,
        body: List<String>,
    ): Diagram {
        val builder = GraphBuilder()
        body
            .flatMap { it.split(';') }
            .map { it.trim() }
            .filter { it.isNotEmpty() && !FLOW_SKIPPED.matches(it) }
            .forEach { chain(it, builder) }
        val direction = header
            .substringAfter(' ', "")
            .trim()
        val horizontal = direction.startsWith("LR") || direction.startsWith("RL")
        return builder.build(horizontal = horizontal)
    }

    private fun flowNode(
        statement: String,
        at: Int,
        builder: GraphBuilder,
    ): Group? {
        val match = FLOW_NODE.matchAt(statement, at) ?: return null
        val raw = match.groupValues[2]
        val label = raw
            .takeIf { it.isNotEmpty() }
            ?.let {
                val inner = it
                    .trimStart('(', '[', '{', '>')
                    .trimEnd(')', ']', '}')
                clean(inner)
            }
        val shape = when {
            raw.startsWith("((") -> Shape.CIRCLE
            raw.startsWith("(") -> Shape.ROUND
            raw.startsWith("{") && !raw.startsWith("{{") -> Shape.DIAMOND
            else -> Shape.BOX
        }
        val node = builder.node(
            DiagramNodeId(match.groupValues[1]),
            label,
            shape,
        )
        return Group(listOf(node), match.range.last + 1)
    }

    private fun group(
        statement: String,
        at: Int,
        builder: GraphBuilder,
    ): Group? {
        val first = flowNode(statement, at, builder) ?: return null
        val nodes = generateSequence(
            first,
        ) { (_, end) ->
                val amp = (end until statement.length)
                    .firstOrNull { !statement[it].isWhitespace() }
                    ?.takeIf { statement[it] == '&' }
                    ?: return@generateSequence null
                flowNode(statement, amp + 1, builder)
            }
            .toList()
        return Group(
            nodes.flatMap { it.nodes },
            nodes.last().end,
        )
    }

    private fun pie(
        header: String,
        body: List<String>,
    ): Diagram {
        val inline = header
            .substringAfter("pie")
            .trim()
            .removePrefix("showData")
            .trim()
        val titles = (listOf(inline) + body).filter { it.startsWith("title") }
        val slices = body
            .mapNotNull { PIE_SLICE.find(it) }
            .mapNotNull { m -> m.groupValues[2].toDoubleOrNull()?.let { Slice(m.groupValues[1], it) } }
        val title = titles
            .firstOrNull()
            ?.removePrefix("title")
            ?.trim()
            .orEmpty()
        return Diagram.Pie(title, slices)
    }

    private fun sequence(body: List<String>): Diagram {
        val actors = LinkedHashMap<DiagramNodeId, DNode>()

        @IgnorableReturnValue
        fun actor(
            name: String,
            label: String? = null,
        ): DiagramNodeId {
            val id = DiagramNodeId(name)
            if (label == null && id in actors) return id
            val shown = clean(label ?: name)
            actors[id] = DNode(id, shown)
            return id
        }
        val steps = body.mapNotNull { line ->
            SEQ_PARTICIPANT
                .find(line)
                ?.let {
                    val alias = it
                        .groupValues[2]
                        .takeIf(String::isNotEmpty)
                    actor(it.groupValues[1], alias)
                    return@mapNotNull null
                }
            SEQ_NOTE
                .find(line)
                ?.let { m ->
                    val over = m
                        .groupValues[1]
                        .split(',')
                        .map { it.trim() }
                        .map { actor(it) }
                    val text = clean(m.groupValues[2])
                    return@mapNotNull Step.Note(over, text)
                }
            SEQ_BLOCK
                .find(line)
                ?.let {
                    val text = "${it.groupValues[1]} ${clean(it.groupValues[2])}".trim()
                    return@mapNotNull Step.Divider(text)
                }
            val m = SEQ_MESSAGE.find(line) ?: return@mapNotNull null
            val arrow = m.groupValues[2]
            val fromName = m
                .groupValues[1]
                .trim()
            val from = actor(fromName)
            val toName = m
                .groupValues[3]
                .trim()
            val to = actor(toName)
            val text = clean(m.groupValues[4])
            val dashed = arrow.startsWith("--")
            val pointed = !arrow.endsWith("x")
            Step.Message(from, to, text, dashed, pointed)
        }
        return Diagram.Sequence(actors.values.toList(), steps)
    }

    private fun state(body: List<String>): Diagram {
        val builder = GraphBuilder()

        fun end(
            name: String,
            id: DiagramNodeId,
        ): DiagramNodeId {
            if (name != "[*]") return builder.node(DiagramNodeId(name), shape = Shape.ROUND)
            return builder.node(id, "", Shape.POINT)
        }
        body.forEach { line ->
            STATE_ALIAS
                .find(line)
                ?.let {
                    val label = clean(it.groupValues[1])
                    builder.node(
                        DiagramNodeId(it.groupValues[2]),
                        label,
                        Shape.ROUND,
                    )
                    return@forEach
                }
            STATE_NAMED
                .find(line)
                ?.let {
                    builder.node(
                        DiagramNodeId(it.groupValues[1]),
                        shape = Shape.ROUND,
                    )
                    return@forEach
                }
            STATE_TRANSITION
                .find(line)
                ?.let { m ->
                    val from = end(
                        m.groupValues[1],
                        DiagramNodeId("[start]"),
                    )
                    val to = end(m.groupValues[2], DiagramNodeId("[end]"))
                    val label = clean(m.groupValues[3])
                    builder.edges += DEdge(from, to, label)
                    return@forEach
                }
            STATE_DESCRIPTION
                .find(line)
                ?.let {
                    val label = clean(it.groupValues[2])
                    builder.node(
                        DiagramNodeId(it.groupValues[1]),
                        label,
                        Shape.ROUND,
                    )
                }
        }
        val horizontal = body.any { it.startsWith("direction LR") }
        return builder.build(horizontal = horizontal)
    }
}

/** The [nodes] of `A & B`, and the offset where their text ends. */
private data class Group(
    val nodes: List<DiagramNodeId>,
    val end: Int,
)

/** Nodes in the order they are first named; a later explicit label replaces the id shown until then. */
private class GraphBuilder {
    val nodes = LinkedHashMap<DiagramNodeId, DNode>()
    val edges = ArrayList<DEdge>()

    fun build(horizontal: Boolean): Diagram.Graph {
        return Diagram.Graph(
            nodes.values.toList(),
            edges.toList(),
            horizontal,
        )
    }

    fun line(
        id: DiagramNodeId,
        text: String,
    ) {
        val key = node(id)
        val known = nodes[key] ?: return
        nodes[id] = known.copy(label = "${known.label}\n$text")
    }

    @IgnorableReturnValue
    fun node(
        id: DiagramNodeId,
        label: String? = null,
        shape: Shape = Shape.BOX,
    ): DiagramNodeId {
        if (label == null && id in nodes) return id
        nodes[id] = DNode(id, label ?: id.value, shape)
        return id
    }
}
