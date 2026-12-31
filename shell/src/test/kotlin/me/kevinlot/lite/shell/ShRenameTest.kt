package me.kevinlot.lite.shell

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/** Rename. */
@RunWith(JUnit4::class)
class ShRenameTest : ShTestCase() {
    @Test
    fun `rename function`() {
        myFixture.checkRename(
            "greet",
            "hello",
            TestFile(
                "a.sh",
                "<caret>greet() { echo hi; }\n<ref>greet\nx=$(<ref>greet)\n",
            ),
        )
    }

    @Test
    fun `rename variable`() {
        myFixture.checkRename(
            "COUNT",
            "TOTAL",
            TestFile(
                "a.sh",
                "<caret>COUNT=1\necho \$<ref>COUNT \"\${<ref>COUNT}\" $(( <ref>COUNT + 1 ))\n<ref>COUNT=2\n",
            ),
        )
    }

    @Test
    fun `rename variable declared in arithmetic or by default`() {
        myFixture.checkRename(
            "i",
            "idx",
            TestFile(
                "a.sh",
                "for ((<ref>i=0; <ref>i<3; <ref>i++)); do echo \$<caret>i; done\n: \"\${<ref>i:=1}\"\n",
            ),
        )
    }
}
