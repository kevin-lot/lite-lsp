package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import me.kevinlot.lite.core.LiteWordSearcher
import me.kevinlot.lite.kotlin.KtFileType

/**
 * Kotlin reads Java accessors as properties (`p.name` for `getName()`), so the word search for "getName" misses them. This searches the
 * property name in Kotlin files, in the scope of the Find Usages dialog.
 */
class KtJavaPropertySearcher : LiteWordSearcher(
    fileType = KtFileType,
) {
    /** A field has the name of its property: the default search already finds it. */
    override fun words(target: PsiElement): List<String> = listOfNotNull((target as? PsiMethod)?.let(::propertyName))

    /** `getName` -> `name`, `isActive` -> `isActive`, `setName` -> `name` (Kotlin synthetic property). */
    private fun propertyName(m: PsiMethod): String? {
        val n = m.name
        val params = m.parameterList.parametersCount
        return when {
            n.startsWith("get") && n.length > 3 && n[3].isUpperCase() && params == 0 -> n.substring(3).replaceFirstChar { it.lowercase() }
            n.startsWith("is") && n.length > 2 && n[2].isUpperCase() && params == 0 -> n
            n.startsWith("set") && n.length > 3 && n[3].isUpperCase() && params == 1 -> n.substring(3).replaceFirstChar { it.lowercase() }
            else -> null
        }
    }
}
