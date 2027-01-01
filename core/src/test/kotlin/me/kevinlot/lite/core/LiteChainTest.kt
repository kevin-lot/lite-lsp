package me.kevinlot.lite.core

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.FakePsiElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteChainTest {
    private val chain = LiteChain { (it as Link).receiver }

    @Test
    fun `the depth does not follow the length`() {
        val last = (1..1_000).fold(
            Link(null),
        ) { receiver, _ -> Link(receiver) }
        var depth = 0
        var deepest = 0
        val lengths = HashMap<PsiElement, Int>()

        fun length(e: PsiElement): Int {
            return chain.read(
                e,
            ) { link ->
                lengths.getOrPut(
                    link,
                ) {
                    depth++
                    deepest = maxOf(deepest, depth)
                    val before = (link as Link)
                        .receiver
                        ?.let(::length)
                        ?: 0
                    depth--
                    before + 1
                }
            }
        }
        assertEquals(1_001, length(last))
        assertTrue("the depth is $deepest", deepest < 64)
    }

    private class Link(
        val receiver: Link?,
    ) : FakePsiElement() {
        override fun getParent(): PsiElement? {
            return receiver
        }
    }
}
