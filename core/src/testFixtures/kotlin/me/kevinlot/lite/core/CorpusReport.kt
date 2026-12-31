package me.kevinlot.lite.core

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import java.util.Random
import org.junit.Assert.assertTrue

@JvmInline
value class Percent(
    val value: Int,
) {
    init {
        require(
            value in 0..100,
        ) { "A percentage is from 0 to 100: $value" }
    }
}

/**
 * How much a report lists (`LITE_SHOW`): at most [errors] files with an error, and at most [misses] names with no
 * target.
 */
enum class CorpusShow(
    val errors: Int,
    val misses: Int,
) {
    ALL(Int.MAX_VALUE, Int.MAX_VALUE),
    NONE(0, 0),
    SAMPLE(60, 80),
}

/** What a corpus run finds: the files with an error, and the names with no target. [title] starts what it prints. */
class CorpusReport(
    private val title: String,
) {
    private val errors = mutableListOf<String>()

    private val misses = mutableListOf<Miss>()

    private val names = sortedMapOf<String, Int>()

    private val started = System.nanoTime()

    private var files = 0

    val ms: Long
        get() {
            return (System.nanoTime() - started) / 1_000_000
        }

    /**
     * Prints the report. Fails over [maxBroken] of the files with an error, or under [minResolved] of the names
     * resolved.
     */
    fun check(
        maxBroken: Percent = Percent(100),
        minResolved: Percent = Percent(0),
    ) {
        print()
        verify(maxBroken, minResolved)
    }

    /** Counts [psi], with its first syntax error, else [unknown]: a character that the lexer does not know. */
    fun file(
        psi: PsiFile,
        path: String = LiteCorpus.path(psi),
        unknown: LexedToken? = null,
    ) {
        files++
        errors += LiteCorpus.firstError(psi, path) ?: unknown?.let { "$path: unknown character '${it.text}'" } ?: return
    }

    /**
     * Counts [element] of the file [path], a name that has a target if [resolved]. The report gives one count for each
     * [kind].
     */
    fun name(
        element: PsiElement,
        resolved: Boolean,
        kind: String = "names",
        path: String = LiteCorpus.path(element),
        text: String = element.text,
    ) {
        names.merge(kind, 1, Int::plus)
        if (resolved) return
        val line = LiteCorpus.line(element, element.textRange.startOffset)
        misses += Miss(
            kind,
            oneLine(text),
            "$path:$line: ${oneLine(element.text)}",
        )
    }

    /** Prints the report, with the lists that `LITE_SHOW` asks for. */
    fun print() {
        println(text(LiteCorpus.show))
    }

    /** Counts [reference], with the name that it covers. */
    fun reference(
        reference: PsiPolyVariantReference,
        kind: String = "references",
        path: String = LiteCorpus.path(reference.element),
    ) {
        name(
            reference.element,
            reference.multiResolve(false).isNotEmpty(),
            kind,
            path,
            reference.canonicalText,
        )
    }

    /** The counts, then the lists that [show] asks for. */
    fun text(show: CorpusShow): String {
        val missed = misses
            .groupingBy { it.kind }
            .eachCount()
        val resolved = names.map { (kind, count) -> ", $kind ${count - (missed[kind] ?: 0)}/$count resolved" }
        // The same seed at each run: two runs give the same sample.
        val places = misses
            .shuffled(Random(1))
            .take(show.misses)
            .map { it.place }
        val counts = "$title: ${files - errors.size}/$files files without errors${resolved.joinToString("")}, $ms ms"
        return (listOf(counts) + mostMissed() + errors.take(show.errors) + places).joinToString("\n  ")
    }

    /** The limits of [check], for a run that prints several reports before it fails. */
    fun verify(
        maxBroken: Percent = Percent(100),
        minResolved: Percent = Percent(0),
    ) {
        val total = names
            .values
            .sum()
        assertTrue(
            "$title: ${errors.size} of $files files with errors:\n" + errors.take(30).joinToString("\n"),
            errors.size * 100L <= files.toLong() * maxBroken.value,
        )
        assertTrue(
            "$title: ${misses.size} of $total names with no target",
            (total - misses.size) * 100L >= total.toLong() * minResolved.value,
        )
    }

    private fun mostMissed(): List<String> {
        if (misses.isEmpty()) return emptyList()
        val counts = misses
            .groupingBy { it.name }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(40)
        return listOf("most missed: " + counts.joinToString { "${it.key}×${it.value}" })
    }

    private fun oneLine(text: String): String {
        return text
            .replace(Regex("\\s+"), " ")
            .take(60)
    }

    private data class Miss(
        val kind: String,
        val name: String,
        val place: String,
    )
}
