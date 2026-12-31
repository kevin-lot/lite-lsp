package me.kevinlot.lite.formats

import me.kevinlot.lite.core.TestFile
import me.kevinlot.lite.core.checkRename
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * The marks of the rename tests: a file that is not as they say must fail. Real files of a format give the references.
 */
@RunWith(JUnit4::class)
class CheckRenameTest : FmtTestCase() {
    private val use = TestFile("main.tf", "x = var.<ref>region\n")

    private val variable = TestFile(
        "vars.tf",
        "variable \"<caret>region\" {}\n",
    )

    @Test
    fun `a change with no mark fails`() {
        fails(
            "var.[zone]",
        ) { myFixture.checkRename(
            "region",
            "zone",
            variable,
            TestFile("main.tf", "x = var.region\n"),
        ) }
    }

    @Test
    fun `a mark before another name fails`() {
        fails(
            "<ref>",
        ) { myFixture.checkRename(
            "region",
            "zone",
            variable,
            TestFile("main.tf", "<ref>x = var.<ref>region\n"),
        ) }
    }

    @Test
    fun `a mark on a name that does not change fails`() {
        fails(
            "# [region]",
        ) { myFixture.checkRename(
            "region",
            "zone",
            variable,
            TestFile(
                "main.tf",
                "x = var.<ref>region\n# <ref>region\n",
            ),
        ) }
    }

    @Test
    fun `the marked names change`() {
        myFixture.checkRename("region", "zone", use, variable)
    }
}
