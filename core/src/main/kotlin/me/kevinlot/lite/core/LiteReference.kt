package me.kevinlot.lite.core

import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache

/**
 * Reference on a name token of [element]: poly-variant (several targets give a chooser), cached per PSI modification,
 * renamed through [written].
 */
abstract class LiteReference<T : PsiElement>(
    element: T,
    private val nameElement: () -> PsiElement?,
) : PsiPolyVariantReferenceBase<T>(
    element,
) {
    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<LiteReference<*>> { ref, _ ->
            ref
                .resolveTargets()
                .distinct()
                .map { PsiElementResolveResult(it) }
                .toTypedArray()
        }
    }

    abstract fun resolveTargets(): List<PsiElement>

    override fun getRangeInElement(): TextRange {
        val id = nameElement() ?: return TextRange.EMPTY_RANGE
        return TextRange.from(
            id.textRange.startOffset - element.textRange.startOffset,
            id.textLength,
        )
    }

    override fun getVariants(): Array<Any> {
        return emptyArray()
    }

    override fun handleElementRename(newElementName: String): PsiElement {
        val id = nameElement() ?: return element
        written(id, newElementName)?.let { id.renameLeaf(it) }
        return element
    }

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        return ResolveCache
            .getInstance(element.project)
            .resolveWithCaching(this, RESOLVER, true, incompleteCode)
    }

    override fun resolve(): PsiElement? {
        return multiResolve(false)
            .firstOrNull()
            ?.element
    }

    /** What a rename to [newName] writes in place of [nameToken], or null when the token keeps its text. */
    protected open fun written(
        nameToken: PsiElement,
        newName: String,
    ): String? {
        return newName
    }
}
