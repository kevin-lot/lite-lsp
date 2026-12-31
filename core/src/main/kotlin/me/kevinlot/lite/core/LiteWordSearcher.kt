package me.kevinlot.lite.core

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.util.Processor

/**
 * Find Usages and rename of a declaration that the code uses under another word (`getName` read as `name`): the IDE
 * searches only the name. The words are searched in the files of [fileType], or in all of them.
 */
abstract class LiteWordSearcher(
    private val caseSensitive: Boolean = true,
    private val context: Short = UsageSearchContext.IN_CODE,
    private val fileType: FileType? = null,
) : QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(
    true,
) {
    /** The other words that name [target] in the code. */
    protected abstract fun words(target: PsiElement): List<String>

    override fun processQuery(
        parameters: ReferencesSearch.SearchParameters,
        consumer: Processor<in PsiReference>,
    ) {
        val target = parameters.elementToSearch
        val asked = parameters.effectiveSearchScope
        val scope = fileType?.let { restrictedScope(asked, it) } ?: asked
        words(target).forEach { parameters.optimizer.searchWord(
            it,
            scope,
            context,
            caseSensitive,
            target,
        ) }
    }
}
