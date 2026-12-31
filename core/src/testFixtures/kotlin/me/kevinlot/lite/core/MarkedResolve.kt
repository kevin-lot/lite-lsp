package me.kevinlot.lite.core

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import com.intellij.testFramework.UsefulTestCase.assertEmpty
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * Resolve tests with markers: `<ref>` marks the reference, `<def>` the name it resolves to.
 * [fixture] opens the `<ref>` file.
 */
class MarkedResolve(
    private val fixture: CodeInsightTestFixture,
    /** The reference has one target, else `<def>` is one of them. */
    private val single: Boolean = false,
    /** The `<ref>` file has no syntax error. */
    private val parses: Boolean = false,
    /**
     * Where the name starts in a declaration that holds more than it (quotes); null for the start of its name
     * identifier.
     */
    private val nameStart: (PsiElement) -> Int? = { null },
) {
    private companion object {
        const val DEF = "<def>"

        const val REF = "<ref>"

        fun describe(targets: List<PsiElement>): List<String> {
            return targets.map { "${(it as? PsiFileSystemItem ?: it.containingFile)?.name}:${it.textOffset} ${it.text?.take(40)}" }
        }

        /**
         * The last names of the path of this element's file, or of the file that holds the code injected there, are
         * [path].
         */
        fun PsiElement.isIn(path: String): Boolean {
            val file = this as? PsiFileSystemItem ?: InjectedLanguageManager.getInstance(project).getTopLevelFile(this)
            return file?.virtualFile?.path?.endsWith("/$path") == true
        }
    }

    /** `<ref>` resolves to `<def>`. */
    fun check(vararg files: TestFile) {
        val marked = write(files)
        val (path, offset) = marked.def ?: error("no <def>: use none() for no target, toFile() for a file")
        val targets = targets(marked)
        val found = accepted(targets)
        assertTrue(
            "resolved to ${describe(targets)}",
            found.any { it.isIn(path) && nameOffset(it) == offset },
        )
    }

    /** `<ref>` resolves to nothing. */
    fun none(vararg files: TestFile) {
        assertEmpty(describe(targets(write(files))))
    }

    /** There is no reference at `<ref>`. */
    fun noReference(vararg files: TestFile) {
        assertEmpty(references(write(files)).map { it.canonicalText })
    }

    /** What `<ref>` resolves to, for the checks a language makes itself. */
    fun targets(vararg files: TestFile): List<PsiElement> {
        return targets(write(files))
    }

    /** `<ref>` resolves to the file at [path] (an import, a link). */
    fun toFile(
        path: String,
        vararg files: TestFile,
    ) {
        val targets = targets(write(files))
        val found = accepted(targets)
        assertTrue(
            "resolved to ${describe(targets)}",
            found.any { it is PsiFile && it.isIn(path) },
        )
    }

    /** `<ref>` resolves to the folder at [path] (a module). */
    fun toFolder(
        path: String,
        vararg files: TestFile,
    ) {
        val targets = targets(write(files))
        val found = accepted(targets)
        assertTrue(
            "resolved to ${describe(targets)}",
            found.any { it is PsiDirectory && it.isIn(path) },
        )
    }

    /** The [targets] a check looks at: with [single], only a target that is alone. */
    private fun accepted(targets: List<PsiElement>): List<PsiElement> {
        return if (single) listOfNotNull(targets.singleOrNull()) else targets
    }

    /** The references that cover `<ref>` in the code injected there: each fragment has its own offsets. */
    private fun injectedReferences(marked: Marked): List<PsiReference> {
        val manager = InjectedLanguageManager.getInstance(fixture.project)
        val leaf = marked
            .file
            .viewProvider
            .allFiles
            .firstNotNullOfOrNull { manager.findInjectedElementAt(it, marked.offset) }
            ?: return emptyList()
        val shift = manager.injectedToHost(leaf, leaf.textOffset) - leaf.textOffset
        return referencesFrom(leaf, marked.offset - shift)
    }

    /** Where the name of [declaration] starts, in the file that holds it on the disk. */
    private fun nameOffset(declaration: PsiElement): Int {
        val start = nameStart(declaration)
            ?: (declaration as? PsiNameIdentifierOwner)?.nameIdentifier?.textOffset
            ?: declaration.textOffset
        return InjectedLanguageManager
            .getInstance(fixture.project)
            .injectedToHost(declaration, start)
    }

    /** The references that cover `<ref>` in its file, else in the code injected there. */
    private fun references(marked: Marked): List<PsiReference> {
        val leaf = marked
            .file
            .findElementAt(marked.offset)
            ?: return emptyList()
        return referencesFrom(leaf, marked.offset).ifEmpty { injectedReferences(marked) }
    }

    /** The references of the innermost element, from [leaf] up, whose reference covers [offset]. */
    private fun referencesFrom(
        leaf: PsiElement,
        offset: Int,
    ): List<PsiReference> {
        return generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile }
            .map { e ->
                e
                    .references
                    .filter { it.rangeInElement.shiftRight(e.textRange.startOffset).containsOffset(offset) }
            }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    private fun targets(marked: Marked): List<PsiElement> {
        val references = references(marked)
        if (references.isEmpty()) fail("no reference at <ref>")
        // Two references with the same targets count once: a bundled plugin can add its own reference beside the one of
        // Lite.
        return references
            .map { ref ->
                (ref as? PsiPolyVariantReference)
                    ?.multiResolve(false)
                    ?.mapNotNull { it.element }
                    ?: listOfNotNull(ref.resolve())
            }
            .distinct()
            .flatten()
    }

    private fun write(files: Array<out TestFile>): Marked {
        val sources = files.map { (path, raw) -> TestFile(path, raw.trimIndent()) }
        sources.forEach { (path, text) -> fixture.addFileToProject(
            path,
            text.replace(DEF, "").replace(REF, ""),
        ) }

        fun marked(
            marker: String,
            other: String,
        ): Position? {
            return sources.firstNotNullOfOrNull { (path, text) ->
                text
                    .replace(other, "")
                    .indexOf(marker)
                    .takeIf { it >= 0 }
                    ?.let { Position(path, it) }
            }
        }
        val (path, offset) = marked(REF, DEF) ?: error("no <ref>")
        val file = fixture.configureFromTempProjectFile(path)
        if (parses) assertNull(LiteCorpus.firstError(file, path))
        return Marked(file, offset, marked(DEF, REF))
    }

    private data class Position(
        val path: String,
        val offset: Int,
    )

    private class Marked(
        val file: PsiFile,
        val offset: Int,
        val def: Position?,
    )
}
