package me.kevinlot.lite.core

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import java.io.File

/**
 * What the corpus tests share (`LITE_<X>_CORPUS`, design/development.md): the folders, their files, the first syntax
 * error. `LITE_<X>_TARGETS=<file>` writes the references and their targets, to compare two versions with `diff`.
 */
object LiteCorpus {
    /** Directories no corpus test enters. */
    val SKIPPED = setOf(".git", "node_modules")

    /** What `LITE_SHOW` asks for: a sample with `1`, the full lists with `all`. */
    val show: CorpusShow
        get() {
            return when (System.getenv("LITE_SHOW")) {
                "all" -> CorpusShow.ALL
                null -> CorpusShow.NONE
                else -> CorpusShow.SAMPLE
            }
        }

    /**
     * The directories of [variable], readable while [disposable] lives; null when it is unset (the test is skipped).
     */
    fun dirs(
        variable: String,
        disposable: Disposable,
    ): List<File>? {
        val dirs = System
            .getenv(variable)
            ?.split(File.pathSeparator)
            ?.map(::File)
            ?: return null
        dirs.forEach { VfsRootAccess.allowRootAccess(disposable, it.path) }
        return dirs
    }

    /**
     * The files of [dirs] that [accept] takes, below [maxBytes], by path; directories named in [skipped] are not
     * entered.
     */
    fun files(
        dirs: List<File>,
        skipped: Set<String> = SKIPPED,
        maxBytes: Long = 1_000_000,
        accept: (File) -> Boolean,
    ): List<File> {
        return dirs
            .flatMap { dir ->
                dir
                    .walkTopDown()
                    .onEnter { it == dir || it.name !in skipped }
                    .filter { it.isFile && it.length() < maxBytes && accept(it) }
                    .toList()
            }
            .sortedBy { it.path }
    }

    /** The first syntax error of [psi]: `<path>:<line>: <description> '<text that follows>'`, or null. */
    fun firstError(
        psi: PsiFile,
        path: String = path(psi),
    ): String? {
        val error = PsiTreeUtil.findChildOfType(psi, PsiErrorElement::class.java) ?: return null
        val next = psi
            .text
            .substring(error.textOffset)
            .take(40)
            .replace('\n', ' ')
        return "$path:${line(error, error.textOffset)}: ${error.errorDescription} '$next'"
    }

    /** The line of [offset] in the file on the disk: [element] can be in code that this file embeds. */
    fun line(
        element: PsiElement,
        offset: Int,
    ): Int {
        val manager = InjectedLanguageManager.getInstance(element.project)
        val contents = manager
            .getTopLevelFile(element)
            .viewProvider
            .contents
        return StringUtil.offsetToLineNumber(
            contents,
            manager.injectedToHost(element, offset),
        ) + 1
    }

    /** The path of the file on the disk that has [element], also when it is in code that this file embeds. */
    fun path(element: PsiElement): String {
        val file = InjectedLanguageManager
            .getInstance(element.project)
            .getTopLevelFile(element)
        return file.virtualFile?.path ?: file.name
    }

    /** [file] read through the VFS, so that what it refers to in other files of the corpus resolves. */
    fun psi(
        project: Project,
        file: File,
    ): PsiFile? {
        return LocalFileSystem
            .getInstance()
            .refreshAndFindFileByIoFile(file)
            ?.let(PsiManager.getInstance(project)::findFile)
    }

    /** Every reference of [psi] (at [path]) with its targets: `<path>:<offset> <text> -> <file>:<offset>…`. */
    fun targets(
        path: String,
        psi: PsiFile,
    ): List<String> {
        val lines = mutableListOf<String>()
        PsiTreeUtil.processElements(
            psi,
        ) { e ->
            for (ref in e.references) {
                if (ref !is PsiPolyVariantReference) continue
                val to = ref
                    .multiResolve(false)
                    .mapNotNull { it.element }
                    .map { "${it.containingFile?.name}:${(it as? PsiNameIdentifierOwner)?.nameIdentifier?.textOffset ?: it.textOffset}" }
                    .sorted()
                lines += "$path:${ref.absoluteRange.startOffset} ${ref.canonicalText} -> ${to.joinToString(" ")}"
            }
            true
        }
        return lines
    }

    /** With [variable] (`LITE_<X>_TARGETS`) set to a file: writes there [lines], computed only then. */
    fun writeTargets(
        variable: String,
        lines: () -> List<String>,
    ) {
        val out = System.getenv(variable) ?: return
        File(out).writeText(lines().joinToString("\n", postfix = "\n"))
    }

    /** The same, with the [targets] of all the references of [files]. */
    fun writeTargets(
        variable: String,
        project: Project,
        files: List<File>,
    ) {
        writeTargets(
            variable,
        ) { files.flatMap { file -> psi(project, file)?.let { targets(file.path, it) }.orEmpty() } }
    }
}
