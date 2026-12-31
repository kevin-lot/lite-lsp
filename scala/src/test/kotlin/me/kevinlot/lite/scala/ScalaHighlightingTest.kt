package me.kevinlot.lite.scala

import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Colors and editor helpers (comments, rainbow brackets). */
@RunWith(JUnit4::class)
class ScalaHighlightingTest : ScalaTestCase() {
    @Test
    fun `color keys keep their saved name`() {
        assertEquals(
            "SCALA_KEYWORD",
            ScalaColors.KEYWORD.externalName,
        )
    }

    @Test
    fun `highlighting has no errors on valid code`() {
        myFixture.configureByText(
            "a.scala",
            "class A(n: Int) {\n  def m(p: Int) = List(1, 2).foreach { i => println(s\"\$i \${p + n}\") }\n}\n"
            + "object A { new A(1).m(1) "
            + "}\n",
        )
        assertEmpty(myFixture.doHighlighting().filter { it.severity.name == "ERROR" })
        myFixture.configureByText(
            "b.scala",
            "enum Color:\n  case Red, Green\n\ngiven ord: Ordering[Color] with\n  def compare(a: Color, b: Color) "
            + "=\n    if a == b then "
            + "0 else 1\n",
        )
        assertEmpty(myFixture.doHighlighting().filter { it.severity.name == "ERROR" })
        assertTrue(myFixture.doHighlighting().any { it.forcedTextAttributesKey == ScalaColors.KEYWORD && it.text == "given" })
    }
}
