package me.kevinlot.lite.formats.infra

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import me.kevinlot.lite.core.LinkPath
import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.formats.Decl
import me.kevinlot.lite.formats.Fmt
import me.kevinlot.lite.formats.JsonPointer
import me.kevinlot.lite.formats.LinkKey
import me.kevinlot.lite.formats.Linker
import me.kevinlot.lite.formats.Links
import me.kevinlot.lite.formats.PathLink
import me.kevinlot.lite.formats.Pointers
import me.kevinlot.lite.formats.Ref
import me.kevinlot.lite.formats.YamlKey
import me.kevinlot.lite.formats.config.Yaml
import me.kevinlot.lite.formats.range

/*
 * GitHub Actions, on top of the YAML keys: a name in `${{ … }}` or `if:` → its job, step, input, output, variable or
 * secret. `needs:` → the job; a local `uses:` → its file, and its `with:` and `secrets:` → what that file declares.
 */
object GithubActions {
    private val CONTEXT = Regex(
        """(?<![.\w-])(needs|steps|inputs|env|matrix|secrets|jobs|github\.event\.inputs)\.([A-Za-z_][\w-]*)(?:\.outputs\.([A-Za-z_][\w-]*))?""",
    )

    private val EXPRESSION = Regex("""\$\{\{[\s\S]*?}}""")

    private val NAME = Regex("""[A-Za-z_][\w-]*""")
    private val OUTPUT = Regex("""(?m)\b([A-Za-z_][\w-]*)=.*>>\s*"?\$\{?GITHUB_OUTPUT""")
    private val VALUE = Regex(
        """["']?[ \t]*:[ \t]*(?:"([^"\n]*)"|'([^'\n]*)'|([^\s#'"][^\n#]*?))[ \t]*(?:#.*)?$""",
        RegexOption.MULTILINE,
    )
    private val COMMENT = Regex("""#[^\n]*""")

    /** The steps of an action are in no job. */
    private val NO_JOB = JobId("")

    private val GIVEN = mapOf(
        "secrets" to "secrets",
        "with" to "inputs",
    )

    /** Declarations and references of a workflow or an action; null for any other YAML. [keys]: [Pointers.yamlKeys]. */
    fun links(
        text: CharSequence,
        keys: List<YamlKey>,
    ): Links? {
        val ordered = keys.map { (range, pointer) -> Key(range, pointer.segments) }
        if (ordered.none { it.path == listOf("jobs") || it.path == listOf("runs") }) return null
        return Reader(text, ordered).links()
    }

    /** Keys tried in order; `ref:` ones are JSON references into another file (a called workflow, a local action). */
    fun resolve(
        file: PsiFile,
        ref: Ref,
        linker: Linker,
    ): List<PsiElement>? {
        if (ref.keys.none { it.kind == "ref" }) return null
        return ref
            .keys
            .firstNotNullOfOrNull { key ->
                val found = if (key.kind == "ref") {
                    Pointers.resolve(file, key.name, linker)
                } else {
                    Fmt.declarations(listOf(file), Yaml, key)
                }
                found.takeIf { it.isNotEmpty() }
            }
            .orEmpty()
    }

    /** The name of a job: `build` of `jobs.build`. */
    @JvmInline
    private value class JobId(
        val value: String,
    ) {
        override fun toString(): String {
            return value
        }
    }

    /** What `id:` calls a step. */
    @JvmInline
    private value class StepId(
        val value: String,
    ) {
        override fun toString(): String {
            return value
        }
    }

    /** The name of a value that `strategy.matrix.include` gives a job. */
    private data class MatrixName(
        val job: JobId,
        val name: String,
    )

    private class Key(
        val range: TextRange,
        val path: List<String>,
    )

    private class Reader(
        private val text: CharSequence,
        private val keys: List<Key>,
    ) {
        // a workflow of a few thousand keys asks these for each of its names: looked up, not scanned
        private val firstIndex = keys
            .indices
            .reversed()
            .associateBy { keys[it].path }
        private val jobs = keys.filter { it.path.size == 2 && it.path[0] == "jobs" }
        private val jobStarts = jobs.map { it.range.startOffset }
        private val steps = steps()
        private val stepStarts = steps.map { keys[it.first].range.startOffset }
        private val envByName = keys
            .map { it.path }
            .filter { it.size >= 2 && it[it.size - 2] == "env" }
            .groupBy { it.last() }
        private val matrixIncludes = keys
            .map { it.path }
            .filter { it.size == 7 && it[0] == "jobs" && it[2] == "strategy" && it[3] == "matrix" && it[4] == "include" }
            .groupBy { MatrixName(JobId(it[1]), it.last()) }

        fun links(): Links {
            val uses = keys
                .indices
                .filter { keys[it].path.last() == "uses" }
                .mapNotNull { index -> value(index)?.takeIf { it.text.startsWith("./") } }
            return Links(
                decls = stepIds() + stepOutputs(),
                paths = uses.map { (range, path) -> PathLink(range, LinkPath(path)) },
                refs = (expressions() + needs() + given()).distinctBy { it.range },
            )
        }

        private fun called(
            job: JobId,
            section: String,
            name: String,
        ): List<LinkKey> {
            return listOfNotNull(local(listOf("jobs", job.value))?.let { LinkKey("ref:$it#/on/workflow_call/$section/${Pointers.escape(name)}") })
        }

        private fun context(
            match: MatchResult,
            offset: Int,
        ): List<Ref> {
            val kind = match.groupValues[1]
            val name = match.groups[2] ?: return emptyList()
            val output = match.groups[3]
            val at = offset + match.range.first
            val job = jobAt(at)

            fun ref(
                group: MatchGroup,
                keys: List<LinkKey>,
            ): Ref {
                return Ref(
                    TextRange.from(
                        offset + group.range.first,
                        group.value.length,
                    ),
                    keys,
                )
            }
            return when (kind) {
                "env" -> listOf(ref(name, env(name.value, at)))
                "inputs",
                "github.event.inputs" -> {
                    listOf(ref(
                        name,
                        listOf(
                            "on/workflow_call/inputs",
                            "on/workflow_dispatch/inputs",
                            "inputs",
                        ).map { LinkKey("key:/$it/${Pointers.escape(name.value)}") },
                    ))
                }
                "jobs",
                "needs" -> {
                    listOfNotNull(
                        ref(
                            name,
                            listOf(pointer(listOf("jobs", name.value))),
                        ),
                        output?.let {
                            ref(
                                it,
                                listOf(pointer(listOf(
                                    "jobs",
                                    name.value,
                                    "outputs",
                                    it.value,
                                )))
                                + called(JobId(name.value), "outputs", it.value),
                            )
                        },
                    )
                }
                "matrix" -> listOf(ref(name, matrix(job, name.value)))
                "secrets" -> listOf(ref(
                    name,
                    listOf(pointer(listOf(
                        "on",
                        "workflow_call",
                        "secrets",
                        name.value,
                    ))),
                ))
                "steps" -> {
                    listOfNotNull(
                        ref(
                            name,
                            listOf(LinkKey("gha:step:$job:${name.value}")),
                        ),
                        output?.let { ref(
                            it,
                            listOf(LinkKey(
                                "gha:stepout:$job:${name.value}:${it.value}",
                            )),
                        ) },
                    )
                }
                else -> emptyList()
            }
        }

        /** The step's own `env`, then the job's, the workflow's, and last the other steps of the job. */
        private fun env(
            name: String,
            offset: Int,
        ): List<LinkKey> {
            val job = jobAt(offset)
            val own = stepAt(offset)?.prefix
            val declared = envByName[name]
                .orEmpty()
                .filter { it[0] != "jobs" || it.getOrNull(1) == job.value }
            return declared
                .sortedBy { path ->
                    when {
                        own != null && path.take(own.size) == own -> 0
                        "steps" !in path -> 1
                        else -> 2
                    }
                }
                .map(::pointer)
        }

        private fun expressions(): List<Ref> {
            val conditions = keys
                .indices
                .filter { keys[it].path.last() == "if" }
                .map { keys[it].range.endOffset until regionEnd(it) }
            return (EXPRESSION.findAll(text).map { it.range } + conditions)
                .flatMap { region ->
                    CONTEXT
                        .findAll(text.subSequence(region.first, region.last + 1))
                        .flatMap { context(it, region.first) }
                }
                .toList()
        }

        /** What a job or a step gives to a local workflow or action: each key leads to the input or secret it fills. */
        private fun given(): List<Ref> {
            return keys
                .filter { it.path.size >= 2 && it.path[it.path.size - 2] in GIVEN }
                .mapNotNull { key ->
                    val owner = key
                        .path
                        .dropLast(2)
                    val target = local(owner) ?: return@mapNotNull null
                    // a job calls a workflow, a step calls an action
                    val place = "on/workflow_call/${GIVEN.getValue(key.path[key.path.size - 2])}"
                        .takeIf { owner.size == 2 }
                        ?: "inputs"
                    Ref(
                        key.range,
                        listOf(LinkKey(
                            "ref:$target#/$place/${Pointers.escape(key.path.last())}",
                        )),
                    )
                }
        }

        private fun jobAt(offset: Int): JobId {
            return jobs
                .getOrNull(lastAtOrBefore(jobStarts, offset))
                ?.path
                ?.get(1)
                ?.let(::JobId)
                ?: NO_JOB
        }

        /** The index of the last of the sorted [starts] that is not after [offset], or -1. */
        private fun lastAtOrBefore(
            starts: List<Int>,
            offset: Int,
        ): Int {
            return starts
                .binarySearch(offset)
                .let { found -> found.takeIf { it >= 0 } ?: (-found - 2) }
        }

        /** The local file a job or a step `uses`, if it does. */
        private fun local(owner: List<String>): String? {
            val index = firstIndex[owner + "uses"] ?: return null
            return value(index)
                ?.text
                ?.takeIf { it.startsWith("./") }
        }

        private fun matrix(
            job: JobId,
            name: String,
        ): List<LinkKey> {
            val base = listOf("jobs", job.value, "strategy", "matrix")
            val included = matrixIncludes[MatrixName(job, name)].orEmpty()
            return (listOf(base + name) + included).map(::pointer)
        }

        /** `needs: a`, `needs: [a, b]` or a list of items under it. */
        private fun needs(): List<Ref> {
            return keys
                .indices
                .filter { keys[it].path.size == 3 && keys[it].path[0] == "jobs" && keys[it].path[2] == "needs" }
                .flatMap { index ->
                    val start = keys[index].range.endOffset
                    val region = COMMENT.replace(
                        text.subSequence(start, regionEnd(index)),
                    ) { " ".repeat(it.value.length) }
                    NAME
                        .findAll(region)
                        .map { Ref(
                            TextRange.from(start + it.range.first, it.value.length),
                            listOf(pointer(listOf("jobs", it.value))),
                        ) }
                }
        }

        private fun pointer(path: List<String>): LinkKey {
            return LinkKey.of(JsonPointer.of(path))
        }

        private fun regionEnd(index: Int): Int {
            return keys
                .getOrNull(index + 1)
                ?.range
                ?.startOffset
                ?: text.length
        }

        private fun stepAt(offset: Int): Step? {
            return steps
                .getOrNull(lastAtOrBefore(stepStarts, offset))
                ?.takeIf { offset < regionEnd(it.last) }
        }

        private fun stepIds(): List<Decl> {
            return steps.mapNotNull { step ->
                val index = firstIndex[step.prefix + "id"] ?: return@mapNotNull null
                value(index)?.let { (range, id) -> Decl(
                    range,
                    LinkKey("gha:step:${step.job}:$id"),
                ) }
            }
        }

        /** `name=value >> $GITHUB_OUTPUT` in the script of a step that has an id. */
        private fun stepOutputs(): List<Decl> {
            return steps
                .filter { it.id != null }
                .flatMap { step ->
                    val region = text.subSequence(
                        keys[step.first].range.startOffset,
                        regionEnd(step.last),
                    )
                    OUTPUT
                        .findAll(region)
                        .mapNotNull { it.groups[1] }
                        .map { group ->
                            val start = keys[step.first].range.startOffset + group.range.first
                            Decl(
                                TextRange.from(start, group.value.length),
                                LinkKey("gha:stepout:${step.job}:${step.id}:${group.value}"),
                            )
                        }
                        .distinctBy { it.key }
                }
        }

        private fun steps(): List<Step> {
            return keys
                .indices
                .mapNotNull { index ->
                    keys[index]
                        .path
                        .indexOf("steps")
                        .takeIf { it >= 0 && keys[index].path.size > it + 2 }
                        ?.let { IndexedValue(index, keys[index].path.take(it + 2)) }
                }
                .groupBy({ it.value }, { it.index })
                .map { (prefix, indices) ->
                    val id = indices
                        .firstOrNull { keys[it].path.size == prefix.size + 1 && keys[it].path.last() == "id" }
                        ?.let(::value)
                        ?.text
                    Step(
                        first = indices.first(),
                        id = id?.let(::StepId),
                        job = prefix.getOrNull(1)?.takeIf { prefix[0] == "jobs" }?.let(::JobId) ?: NO_JOB,
                        last = indices.last(),
                        prefix = prefix,
                    )
                }
        }

        /** The one-line value of the key at [index]: its range without quotes, and its text. */
        private fun value(index: Int): TextSpan? {
            val match = VALUE.matchAt(text, keys[index].range.endOffset) ?: return null
            val group = match
                .groups
                .drop(1)
                .firstOrNull { it != null }
                ?: return null
            return TextSpan(range(0, group.range), group.value)
        }
    }

    private class Step(
        val job: JobId,
        val prefix: List<String>,
        val first: Int,
        val last: Int,
        val id: StepId?,
    )
}
