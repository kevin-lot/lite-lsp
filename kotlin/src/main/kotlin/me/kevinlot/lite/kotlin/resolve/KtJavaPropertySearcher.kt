package me.kevinlot.lite.kotlin.resolve

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiReference
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.search.searches.MethodReferencesSearch
import com.intellij.util.Processor
import me.kevinlot.lite.core.LiteWordSearcher
import me.kevinlot.lite.core.restrictedScope
import me.kevinlot.lite.kotlin.KtFileType
import me.kevinlot.lite.kotlin.psi.KtNames

/** The same search for the Find Usages and the rename of Java, which ask for the uses of a method apart. */
class KtJavaPropertyMethodSearcher : QueryExecutorBase<PsiReference, MethodReferencesSearch.SearchParameters>(
    true,
) {
    override fun processQuery(
        parameters: MethodReferencesSearch.SearchParameters,
        consumer: Processor<in PsiReference>,
    ) {
        val method = parameters.method
        val property = propertyName(method) ?: return
        val scope = restrictedScope(
            parameters.effectiveSearchScope,
            KtFileType,
        )
        parameters
            .optimizer
            .searchWord(
                property,
                scope,
                UsageSearchContext.IN_CODE,
                true,
                method,
            )
    }
}

/**
 * Kotlin reads Java accessors as properties (`p.name` for `getName()`), so the word search for "getName" misses them.
 * This searches the property name in Kotlin files, in the scope of the Find Usages dialog.
 */
class KtJavaPropertySearcher : LiteWordSearcher(
    fileType = KtFileType,
) {
    /** A field has the name of its property: the default search already finds it. */
    override fun words(target: PsiElement): List<String> {
        return listOfNotNull((target as? PsiMethod)?.let(::propertyName))
    }
}

/**
 * The name that Kotlin gives to [method]: the property of an accessor, `keys` for `keySet()`, or null when it has no
 * other name.
 */
private fun propertyName(method: PsiMethod): String? {
    KtJava
        .renamed(method)
        ?.let { return it }
    val arity = if (method.name.startsWith("set")) 1 else 0
    return KtNames
        .propertyOf(method.name)
        ?.takeIf { method.parameterList.parametersCount == arity }
}
