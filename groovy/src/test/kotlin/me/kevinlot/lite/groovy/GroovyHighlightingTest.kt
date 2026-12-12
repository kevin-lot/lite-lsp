package me.kevinlot.lite.groovy

/** Colors and editor helpers (comments, rainbow brackets). */
class GroovyHighlightingTest : GroovyTestCase() {
    fun `test color keys keep their saved name`() = assertEquals("GROOVY_KEYWORD", GroovyColors.KEYWORD.externalName)

    fun `test highlighting has no errors on valid code`() {
        myFixture.configureByText(
            "a.groovy",
            "class A { int n\n  def m(int p) { [1, 2].each { println \"\$it \${p + n}\" } } }\nnew A().m(1)\n",
        )
        assertEmpty(myFixture.doHighlighting().filter { it.severity.name == "ERROR" })
    }
}
