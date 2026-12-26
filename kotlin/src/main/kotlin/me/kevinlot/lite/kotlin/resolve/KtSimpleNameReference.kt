package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiElement
import me.kevinlot.lite.core.LiteReference
import me.kevinlot.lite.kotlin.psi.KtNameReferenceExpression
import me.kevinlot.lite.kotlin.psi.KtNames
import me.kevinlot.lite.kotlin.upstream.lexer.KtTokens

/** Reference of any simple name: local, member, top-level, import segment, type, Java class. */
class KtSimpleNameReference(
    element: KtNameReferenceExpression,
) : LiteReference<KtNameReferenceExpression>(
    element,
    { element.identifier },
) {
    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        if (nameToken.node.elementType != KtTokens.IDENTIFIER) return null
        val name = if (KtCatalog.isEntry(resolve())) KtCatalog.renamed(element, newName) ?: return null else newName
        return KtNames.written(name)
    }

    override fun resolveTargets(): List<PsiElement> = KtResolver.resolve(element)
}
