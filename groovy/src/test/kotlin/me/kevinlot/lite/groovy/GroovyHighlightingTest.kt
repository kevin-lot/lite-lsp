package me.kevinlot.lite.groovy

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments, rainbow brackets). */
@RunWith(JUnit4::class)
class GroovyHighlightingTest : GroovyTestCase() {
    @Test
    fun `color keys keep their saved name`() {
        assertEquals(
            "GROOVY_KEYWORD",
            GroovyColors.KEYWORD.externalName,
        )
    }

    @Test
    fun `highlighting has no errors on valid code`() {
        myFixture.configureByText(
            "a.groovy",
            "class A { int n\n  def m(int p) { [1, 2].each { println \"\$it \${p + n}\" } } }\nnew A().m(1)\n",
        )
        assertEmpty(myFixture.doHighlighting().filter { it.severity.name == "ERROR" })
    }
}
