package me.kevinlot.lite.core

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import java.io.File

/**
 * What the real-world corpus tests share (`LITE_<X>_CORPUS=<dir:dir>`, docs/development.md): the directories, their files,
 * the first syntax error of a file, and the references with their targets that `LITE_<X>_TARGETS=<file>` writes, to `diff`
 * the resolution of two versions.
 */
object LiteCorpus {
    /** `LITE_SHOW` is set: the test prints its misses. */
    val show: Boolean get() = System.getenv("LITE_SHOW") != null

    /** The directories of [variable], readable while [disposable] lives; null when it is unset (the test is skipped). */
    fun dirs(
        variable: String,
        disposable: Disposable,
    ): List<File>? {
        val dirs = System.getenv(variable)?.split(File.pathSeparator)?.map(::File) ?: return null
        dirs.forEach { VfsRootAccess.allowRootAccess(disposable, it.path) }
        return dirs
    }

    /** The files of [dirs] that [accept] takes, below [maxBytes], by path; directories named in [skipped] are not entered. */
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

    /** [file] read through the VFS, so that what it refers to in other files of the corpus resolves. */
    fun psi(
        project: Project,
        file: File,
    ): PsiFile? = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)?.let(PsiManager.getInstance(project)::findFile)

    /** The first syntax error of [psi]: `<path>:<line>: <description> '<text that follows>'`, or null. */
    fun firstError(
        psi: PsiFile,
        path: String = psi.virtualFile?.path ?: psi.name,
    ): String? {
        val error = PsiTreeUtil.findChildOfType(psi, PsiErrorElement::class.java) ?: return null
        val text = psi.text
        val line = text.substring(0, error.textOffset).count { it == '\n' } + 1
        return "$path:$line: ${error.errorDescription} '${text.substring(error.textOffset).take(40).replace('\n', ' ')}'"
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

    /** Directories no corpus test enters. */
    val SKIPPED = setOf(".git", "node_modules")
}
