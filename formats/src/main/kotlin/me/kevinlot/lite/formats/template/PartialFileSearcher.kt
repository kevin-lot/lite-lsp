package me.kevinlot.lite.formats.template

import com.intellij.psi.PsiElement
import com.intellij.psi.search.UsageSearchContext
import me.kevinlot.lite.core.LiteWordSearcher
import me.kevinlot.lite.formats.FmtFile

/** A partial is named without its underscore: `_base.scss` is `@use "base"`, `_footer.hbs` is `{{> footer}}`. */
class PartialFileSearcher : LiteWordSearcher(
    context = UsageSearchContext.ANY,
) {
    override fun words(target: PsiElement): List<String> {
        val name = (target as? FmtFile)
            ?.virtualFile
            ?.nameWithoutExtension
            .orEmpty()
        return listOf(name.removePrefix("_")).filter { it.isNotEmpty() && it != name }
    }
}
