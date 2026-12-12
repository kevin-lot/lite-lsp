package me.kevinlot.lite.formats

import com.intellij.lang.LanguageBraceMatching
import com.intellij.lang.findUsages.LanguageFindUsages
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import me.kevinlot.lite.formats.infra.Hcl

class FmtIdeTest : BasePlatformTestCase() {
    fun `test each format pairs its own braces`() {
        val matcher = LanguageBraceMatching.INSTANCE.forLanguage(Hcl.language)
        val pairs = matcher.pairs.map { it.leftBraceType to it.rightBraceType }
        val expected = listOf(Cat.LBRACE to Cat.RBRACE, Cat.LBRACKET to Cat.RBRACKET, Cat.LPAREN to Cat.RPAREN)
        assertEquals(expected.map { (left, right) -> Hcl.token(left) to Hcl.token(right) }, pairs)
        assertEquals(listOf(true, false, false), matcher.pairs.map { it.isStructural })
        assertEquals(3, matcher.getCodeConstructStart(null, 3))
    }

    fun `test find usages takes declarations only, and names their kind`() {
        val file = myFixture.configureByText("Makefile", "build:\n\techo hi\n\nall: build\n")
        val words = PsiTreeUtil.findChildrenOfType(file, FmtWord::class.java)
        val provider = LanguageFindUsages.INSTANCE.forLanguage(file.language)
        val declaration = words.first { it.decl != null }
        val other = words.first { it.decl == null }
        assertTrue(provider.canFindUsagesFor(declaration))
        assertFalse(provider.canFindUsagesFor(other))
        assertEquals("build", provider.getDescriptiveName(declaration))
        assertEquals("build", provider.getNodeText(declaration, true))
        assertEquals("name", provider.getType(other))
        assertEquals("target", provider.getType(declaration))
    }
}
