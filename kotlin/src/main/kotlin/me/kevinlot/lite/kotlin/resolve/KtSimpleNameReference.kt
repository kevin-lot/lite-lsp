package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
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
    /** The reference goes to the getter, but `p.name = x` calls the setter. */
    override fun isReferenceTo(element: PsiElement): Boolean = super.isReferenceTo(element) || (element is PsiMethod && isWriteBy(element))

    override fun resolveTargets(): List<PsiElement> = KtResolver.resolve(element)

    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        if (nameToken.node.elementType != T.IDENT) return null
        val target = resolve()
        val name = when {
            KtCatalog.isEntry(target) -> KtCatalog.renamed(element, newName) ?: return null
            isPropertyOf(target) -> KtNames.propertyOf(newName) ?: newName
            else -> newName
        }
        return KtNames.written(name)
    }

    /** Whether the code reads the accessor [target] as a property: `p.name` for `getName()`. `p::isOpen` names the method. */
    private fun isPropertyOf(target: PsiElement?): Boolean {
        val name = (target as? PsiMethod)?.name ?: return false
        val isMethodName = element.referencedName == name && KtResolver.isCall(element)
        return !isMethodName && element.referencedName == KtNames.propertyOf(name)
    }

    private fun isWriteBy(setter: PsiMethod): Boolean {
        if (!setter.name.startsWith("set") || setter.parameterList.parametersCount != 1) return false
        if (KtNames.propertyOf(setter.name) != element.referencedName || !KtResolver.isAssigned(element)) return false
        val owner = setter.containingClass ?: return false
        return multiResolve(false)
            .mapNotNull { (it.element as? PsiMethod)?.containingClass }
            .any { it == owner || it.isInheritor(owner, true) || owner.isInheritor(it, true) }
    }
}
