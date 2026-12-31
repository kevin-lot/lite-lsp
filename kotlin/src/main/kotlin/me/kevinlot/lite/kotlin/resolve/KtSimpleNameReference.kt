package me.kevinlot.lite.kotlin.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiMethod
import com.intellij.psi.util.MethodSignatureUtil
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
    /**
     * A use of a method is a use of the ones that it overrides. The target of `p.name = x` is the getter, but it calls
     * the setter.
     */
    override fun isReferenceTo(element: PsiElement): Boolean {
        if (super.isReferenceTo(element)) return true
        if (element !is PsiMethod) return false
        return methods().any { MethodSignatureUtil.isSuperMethod(element, it) } || isWriteBy(element)
    }

    override fun resolveTargets(): List<PsiElement> {
        return KtResolver.resolve(element)
    }

    override fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        if (nameToken.node.elementType != T.IDENT) return null
        val name = when {
            KtCatalog.isEntry(resolve()) -> KtCatalog.renamed(element, newName) ?: return null
            methods().any(::isPropertyOf) -> KtNames.propertyOf(newName) ?: newName
            else -> newName
        }
        return KtNames.written(name)
    }

    /**
     * Whether the code reads the accessor [target] as a property: `p.name` for `getName()`. `p::isOpen` names the
     * method.
     */
    private fun isPropertyOf(target: PsiMethod): Boolean {
        val name = target.name
        val isMethodName = element.referencedName == name && KtResolver.isCall(element)
        return !isMethodName && element.referencedName == KtNames.propertyOf(name)
    }

    private fun isWriteBy(setter: PsiMethod): Boolean {
        if (!setter.name.startsWith("set") || setter.parameterList.parametersCount != 1) return false
        if (KtNames.propertyOf(setter.name) != element.referencedName || !KtResolver.isAssigned(element)) return false
        val owner = setter.containingClass ?: return false
        return methods()
            .mapNotNull { it.containingClass }
            .any { it == owner || it.isInheritor(owner, true) || owner.isInheritor(it, true) }
    }

    private fun methods(): List<PsiMethod> {
        return multiResolve(false).mapNotNull { it.element as? PsiMethod }
    }
}
