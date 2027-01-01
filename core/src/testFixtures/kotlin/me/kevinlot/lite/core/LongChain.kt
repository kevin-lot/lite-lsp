package me.kevinlot.lite.core

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.junit.Assert.assertEquals

/** Each name of `a.b().b()…`, between [before] and [after], has a target. */
class LongChain(
    private val fixture: CodeInsightTestFixture,
    private val before: TestFile,
    private val after: String = "",
) {
    private companion object {
        const val LENGTH = 200
        val NAME = Regex("""\.(\w+)""")
    }

    /** The last name first, as its type needs the types of all the others. */
    fun check(vararg links: String) {
        links.forEach { link ->
            val name = NAME
                .find(link)
                ?.groupValues
                ?.last()
            val file = fixture.configureByText(
                before.path,
                before.text + link.repeat(LENGTH) + after,
            )
            val references = PsiTreeUtil
                .collectElements(
                    file,
                ) { it.textRange.endOffset > before.text.length }
                .flatMap { it.references.filterIsInstance<PsiPolyVariantReference>() }
                .filter { it.canonicalText == name && it.absoluteRange.startOffset >= before.text.length }
                .sortedByDescending { it.absoluteRange.endOffset }
            val found = references.count { it.multiResolve(false).isNotEmpty() }
            assertEquals(
                "the names of $link",
                LENGTH,
                references.size,
            )
            assertEquals(
                "the names of $link that have a target",
                LENGTH,
                found,
            )
        }
    }
}
