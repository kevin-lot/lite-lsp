package me.kevinlot.lite.scala


/** Colors and editor helpers (comments, rainbow brackets). */
class ScalaHighlightingTest : ScalaTestCase() {
    fun `test annotation class`() = one("""
        class <def>ScenarioName(name: String) extends scala.annotation.StaticAnnotation
        class A { @<ref>ScenarioName("x") val scn = 1 }
    """)

    fun `test highlighting has no errors on valid code`() {
        myFixture.configureByText("a.scala", "class A(n: Int) {\n  def m(p: Int) = List(1, 2).foreach { i => println(s\"\$i \${p + n}\") }\n}\nobject A { new A(1).m(1) }\n")
        assertEmpty(myFixture.doHighlighting().filter { it.severity.name == "ERROR" })
        myFixture.configureByText("b.scala", "enum Color:\n  case Red, Green\n\ngiven ord: Ordering[Color] with\n  def compare(a: Color, b: Color) =\n    if a == b then 0 else 1\n")
        assertEmpty(myFixture.doHighlighting().filter { it.severity.name == "ERROR" })
        assertTrue(myFixture.doHighlighting().any { it.forcedTextAttributesKey == ScalaColors.KEYWORD && it.text == "given" })
    }
}
