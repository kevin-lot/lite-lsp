package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiMethod
import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.kotlin.lexer.KtTokens as T
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import me.kevinlot.lite.kotlin.psi.KtNames

/** Reference of any simple name: local, member, top-level, import segment, type, Java class. */
class KtSimpleNameReference(
    element: KtNameReferenceExpression,
) : LiteReference<KtNameReferenceExpression>(
    element,
    { element.identifier },
) {
    override fun resolveTargets(): List<PsiElement> = KtResolver.resolve(element)

    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        if (nameToken.node.elementType != T.IDENT) return null
        val target = resolve()
        val name = when {
            KtCatalog.isEntry(target) -> KtCatalog.renamed(element, newName) ?: return null
            target is PsiMethod && nameToken.text != target.name -> KtNames.propertyOf(newName) ?: newName
            else -> newName
        }
        return KtNames.written(name)
    }
}
