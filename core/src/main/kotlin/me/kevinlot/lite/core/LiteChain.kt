package me.kevinlot.lite.core

import com.intellij.psi.PsiElement

/**
 * Reads the type of `a.b().c()` from its start: its length does not make the recursion deep. [receiver] gives the
 * expression whose type another one needs first, such as `a.b()` for `a.b().c`.
 */
class LiteChain(
    private val receiver: (PsiElement) -> PsiElement?,
) {
    private companion object {
        /** The receivers that one level of recursion reads: a guard of 64 levels then takes 2 048 of them. */
        const val STEP = 32
    }

    /** What [typeOf] gives for [expression]. It must keep its results: it runs on the receivers only for that. */
    fun <T> read(
        expression: PsiElement,
        typeOf: (PsiElement) -> T,
    ): T {
        generateSequence(receiver(expression), receiver)
            .take(STEP)
            .toList()
            .asReversed()
            .forEach { val _ = typeOf(it) }
        return typeOf(expression)
    }
}
