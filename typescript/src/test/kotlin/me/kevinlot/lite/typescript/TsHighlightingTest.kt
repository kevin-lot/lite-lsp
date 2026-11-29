package me.kevinlot.lite.typescript


/** Colors and editor helpers (comments, rainbow brackets). */
class TsHighlightingTest : TsTestCase() {
    fun `test annotated parameter`() = one("class A { <def>x = 1 }\nfunction f(a: A) { return a.<ref>x; }")
}
