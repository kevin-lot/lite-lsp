package me.kevinlot.lite.formats

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import me.kevinlot.lite.core.CorpusReport
import me.kevinlot.lite.core.CorpusShow
import me.kevinlot.lite.core.LexedToken
import me.kevinlot.lite.core.Percent
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * The corpus tests need a corpus, this one does not. A shell file gives the syntax errors, a Terraform file the
 * references.
 */
@RunWith(JUnit4::class)
class CorpusReportTest : FmtTestCase() {
    private val report = CorpusReport("test")

    @Test
    fun `a character that the lexer does not know is an error`() {
        val file = script("echo\n")
        report.file(
            file,
            "a.sh",
            LexedToken(file.node.elementType, "§", 0, 0),
        )
        assertEquals(
            listOf(
                "test: 0/1 files without errors",
                "a.sh: unknown character '§'",
            ),
            lines(CorpusShow.ALL),
        )
    }

    @Test
    fun `a file counts one time with its first error`() {
        report.file(script("if\nif\n"), "a.sh")
        report.file(script("echo\n"), "b.sh")
        assertEquals(
            listOf("test: 1/2 files without errors"),
            lines(CorpusShow.NONE),
        )
        val error = lines(CorpusShow.ALL)
            .drop(1)
            .single()
        assertTrue(error, error.startsWith("a.sh:"))
    }

    @Test
    fun `an embedded code gives the file and the line of its host`() {
        val text = "jobs:\n  build:\n    steps:\n      - run: |\n          echo\n          if\n"
        val host = myFixture.addFileToProject(".github/workflows/ci.yml", text)
        val manager = InjectedLanguageManager.getInstance(project)
        val leaf = manager.findInjectedElementAt(host, text.indexOf("echo")) ?: error("no shell in the run block")
        report.file(leaf.containingFile)
        report.name(leaf, false)
        val places = lines(CorpusShow.ALL).drop(2)
        assertEquals(
            "/src/.github/workflows/ci.yml:5: echo",
            places.last(),
        )
        assertTrue(
            places.first(),
            places.first().matches(Regex(
                "/src/.github/workflows/ci.yml:[67]: .*",
            )),
        )
    }

    @Test
    fun `the check fails over the rate of errors`() {
        report.file(script("if\n"))
        report.file(script("echo\n"))
        report.check(maxBroken = Percent(50))
        fails(
            "1 of 2 files with errors",
        ) { report.check(maxBroken = Percent(49)) }
    }

    @Test
    fun `the check fails under the rate of names resolved`() {
        countLinks()
        report.check(minResolved = Percent(33))
        fails(
            "2 of 3 names with no target",
        ) { report.check(minResolved = Percent(34)) }
    }

    @Test
    fun `the names with no target have their count and their line`() {
        countLinks()
        val counts = listOf(
            "test: 0/0 files without errors, links 1/3 resolved",
            "most missed: zone×2",
        )
        assertEquals(counts, lines(CorpusShow.NONE))
        val places = lines(CorpusShow.ALL)
            .drop(2)
            .sorted()
        assertEquals(
            listOf(
                "/src/main.tf:3: var.zone",
                "/src/main.tf:4: var.zone",
            ),
            places,
        )
    }

    @Test
    fun `the print gives the report and does not fail`() {
        report.file(script("if\n"))
        report.print()
        fails(
            "1 of 1 files with errors",
        ) { report.verify(maxBroken = Percent(0)) }
    }

    private fun countLinks() {
        val file = myFixture.configureByText(
            "main.tf",
            "variable \"region\" {}\nx = var.region\ny = var.zone\nz = var.zone\n",
        )
        PsiTreeUtil
            .findChildrenOfType(file, FmtWord::class.java)
            .flatMap { it.references.toList() }
            .filterIsInstance<PsiPolyVariantReference>()
            .forEach { report.reference(it, "links") }
    }

    /** The lines of the report, without the time. */
    private fun lines(show: CorpusShow): List<String> {
        return report
            .text(show)
            .lines()
            .map { it.trim().replace(Regex(", \\d+ ms$"), "") }
    }

    private fun script(text: String): PsiFile {
        return myFixture.configureByText("a.sh", text)
    }
}
