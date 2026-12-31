package me.kevinlot.lite.core

import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.ObjectUtils
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FileBasedIndexExtension
import com.intellij.util.indexing.FileContent
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.KeyDescriptor
import com.intellij.util.io.VoidDataExternalizer

/**
 * "Key -> files" index for one language: values are not stored, matching files are re-read (and their PSI cached) on
 * query. Enough for names, packages and impl/extension lookups.
 */
abstract class LiteKeysIndex<F : PsiFile>(
    private val fileType: LanguageFileType,
    private val fileClass: Class<F>,
) : FileBasedIndexExtension<String, Void>() {
    abstract fun keys(file: F): Collection<String>

    override fun dependsOnFileContent(): Boolean {
        return true
    }

    fun files(
        project: Project,
        key: String,
        scope: GlobalSearchScope = GlobalSearchScope.allScope(project),
    ): Collection<VirtualFile> {
        return FileBasedIndex
            .getInstance()
            .getContainingFiles(name, key, scope)
    }

    override fun getIndexer(): DataIndexer<String, Void, FileContent> {
        return DataIndexer { input ->
            ObjectUtils
                .tryCast(input.psiFile, fileClass)
                ?.let(::keys)
                .orEmpty()
                .associateWith { null }
        }
    }

    override fun getInputFilter(): DefaultFileTypeSpecificInputFilter {
        return DefaultFileTypeSpecificInputFilter(fileType)
    }

    override fun getKeyDescriptor(): KeyDescriptor<String> {
        return EnumeratorStringDescriptor.INSTANCE
    }

    override fun getValueExternalizer(): VoidDataExternalizer {
        return VoidDataExternalizer.INSTANCE
    }

    override fun getVersion(): Int {
        return 1
    }

    /** The files that have [key], read as PSI, in path order: the index gives them in no stable order. */
    fun psiFiles(
        project: Project,
        key: String,
        scope: GlobalSearchScope,
    ): List<F> {
        val manager = PsiManager.getInstance(project)
        return files(project, key, scope)
            .sortedBy { it.path }
            .mapNotNull { ObjectUtils.tryCast(manager.findFile(it), fileClass) }
    }
}
