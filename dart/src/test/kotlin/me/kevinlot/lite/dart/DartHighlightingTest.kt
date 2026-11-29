package me.kevinlot.lite.dart


/** Colors and editor helpers (comments, rainbow brackets). */
class DartHighlightingTest : DartTestCase() {
    fun `test named argument of an annotation`() = one("class Tag { const Tag({String <def>label = ''}); } @Tag(<ref>label: 'x') void f() {}")

    fun `test annotator colors`() {
        myFixture.configureByText("a.dart", "class A { int n = 0; void m(int p) { g(p); } }\nvoid g(int v) {}\n@override A make({A? other}) => A();")
        val keys = myFixture.doHighlighting().mapNotNull { it.forcedTextAttributesKey }.toSet()
        assertTrue(keys.toString(), keys.containsAll(listOf(DartColors.CLASS, DartColors.FIELD, DartColors.FUNCTION_DECL, DartColors.PARAMETER, DartColors.FUNCTION_CALL, DartColors.TYPE)))
    }
}
