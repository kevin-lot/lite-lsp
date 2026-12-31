/*
 * Shell scripts in other formats (`run: |`, `RUN`, recipes): one token, read as Lite Shell found by id, with no compile
 * link. What the format itself links (`${{ … }}`, `$(VAR)`, `{{name}}`) stays its own: the shell sees a plain word.
 */

package me.kevinlot.lite.formats

import com.intellij.lang.Language
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.EmbeddedCode
import me.kevinlot.lite.core.TextSpan
import me.kevinlot.lite.core.color

/** Where a format holds shell text, and what it writes into it before the shell reads it. */
abstract class ScriptRules {
    /** Texts the format replaces itself, with what the shell reads in their place. */
    open val substitutions: List<Substitution> = emptyList()

    /**
     * The lines of the script in [word] (offsets in its text), without what is not shell (indentation, `@` prefixes);
     * none when it is no shell script.
     */
    abstract fun lines(
        word: FmtWord,
        file: FmtFile,
    ): List<TextRange>
}

/** What the shell reads in place of each match of [pattern]. */
data class Substitution(
    val pattern: Regex,
    val replacement: String,
)

class ScriptInjector : MultiHostInjector {
    override fun elementsToInjectIn(): List<Class<out PsiElement>> {
        return listOf(FmtWord::class.java)
    }

    override fun getLanguagesToInject(
        registrar: MultiHostRegistrar,
        context: PsiElement,
    ) {
        val word = context as? FmtWord ?: return
        val shell = Language.findLanguageByID("LiteShell") ?: return
        Scripts
            .code(word)
            .inject(registrar, shell, word)
    }
}

/** In a script, the names the format links keep a color of their own: the shell does not see them. */
class ScriptNamesAnnotator : Annotator {
    override fun annotate(
        element: PsiElement,
        holder: AnnotationHolder,
    ) {
        val word = element as? FmtWord ?: return
        if ((word.node.firstChildNode?.elementType as? FmtToken)?.cat != Cat.TEXT) return
        val key = Cat.VARIABLE.key ?: return
        Fmt
            .links(word.containingFile)
            .refsIn(word.textRange)
            .forEach {
                holder
                    .newSilentAnnotation(HighlightSeverity.INFORMATION)
                    .range(it.range)
                    .textAttributes(key)
                    .create()
            }
    }
}

object Scripts {
    /** A name the format resolves is given to the shell as a plain word. */
    const val PLACEHOLDER = "__name__"

    /** The script that [word] holds, with no piece when it is no script. */
    fun code(word: FmtWord): EmbeddedCode {
        val file = word.containingFile as? FmtFile ?: return EmbeddedCode(emptyList())
        val rules = file.format.scripts ?: return EmbeddedCode(emptyList())
        val lines = rules
            .lines(word, file)
            .ifEmpty { return EmbeddedCode(emptyList()) }
        val replaced = replaced(word, file, rules)
        return EmbeddedCode(lines.flatMap { line -> EmbeddedCode.of(
            line,
            replaced.filter { line.contains(it.range) },
        ).pieces })
    }

    /**
     * Each line of [body] from [from] on, with its line break, after at most [indent] blanks (not for the first line
     * when [first] is false).
     */
    fun lines(
        body: String,
        from: Int = 0,
        indent: Int = 0,
        first: Boolean = false,
    ): List<TextRange> {
        val starts = (
            listOf(from)
            + (from until body.length).filter { body[it] == '\n' }.map { it + 1 }.filter { it < body.length }
        )
        return starts
            .mapIndexed { index, start ->
                val end = starts.getOrNull(index + 1) ?: body.length
                val blanks = body
                    .substring(start, end)
                    .takeWhile { it == ' ' || it == '\t' }
                    .length
                    .coerceAtMost(indent)
                    .takeIf { index > 0 || first }
                    ?: 0
                TextRange(start + blanks, end)
            }
            .filter { !it.isEmpty }
    }

    /** What the format replaces or links in the script, outermost first when two overlap. */
    private fun replaced(
        word: FmtWord,
        file: FmtFile,
        rules: ScriptRules,
    ): List<TextSpan> {
        val text = word.text
        val offset = word.textRange.startOffset
        val links = Fmt.links(file)
        val substituted = rules
            .substitutions
            .flatMap { (regex, replacement) -> regex.findAll(text).map { TextSpan(range(0, it.range), replacement) } }
        val named = (
            links.refsIn(word.textRange).filter { Fmt.resolve(word, it).isNotEmpty() }.map { it.range }
            + links.pathsIn(word.textRange).filter {
                file.format.linker?.resolvePath(file, it.path) != null
            }.map { it.range }
        )
        val all = (
            substituted
            + named.map {
                val shifted = it.shiftLeft(offset)
                TextSpan(shifted, PLACEHOLDER)
            }
        )
            .sortedWith(compareBy(
                { it.range.startOffset },
                { -it.range.length },
            ))
        return all.fold(
            emptyList(),
        ) { kept, cut -> kept.takeIf { it.isNotEmpty() && cut.range.startOffset < it.last().range.endOffset } ?: (
            kept
            + cut
        ) }
    }
}
