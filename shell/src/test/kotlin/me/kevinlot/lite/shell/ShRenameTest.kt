package me.kevinlot.lite.shell


/** Rename. */
class ShRenameTest : ShTestCase() {
    fun `test rename function`() {
        myFixture.configureByText("a.sh", "gre<caret>et() { echo hi; }\ngreet\nx=$(greet)\n")
        myFixture.renameElementAtCaret("hello")
        myFixture.checkResult("hello() { echo hi; }\nhello\nx=$(hello)\n")
    }

    fun `test rename variable`() {
        myFixture.configureByText("a.sh", "CO<caret>UNT=1\necho \$COUNT \"\${COUNT}\" $(( COUNT + 1 ))\nCOUNT=2\n")
        myFixture.renameElementAtCaret("TOTAL")
        myFixture.checkResult("TOTAL=1\necho \$TOTAL \"\${TOTAL}\" $(( TOTAL + 1 ))\nTOTAL=2\n")
    }

    fun `test rename variable declared in arithmetic or by default`() {
        myFixture.configureByText("a.sh", "for ((i=0; i<3; i++)); do echo \$<caret>i; done\n: \"\${i:=1}\"\n")
        myFixture.renameElementAtCaret("idx")
        myFixture.checkResult("for ((idx=0; idx<3; idx++)); do echo \$idx; done\n: \"\${idx:=1}\"\n")
    }
}
