package me.kevinlot.lite.formats

import me.kevinlot.lite.formats.data.CsvPreviewEditor
import me.kevinlot.lite.formats.data.CsvSplitEditorProvider
import me.kevinlot.lite.formats.data.CsvTable
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class CsvTest : FmtTestCase() {
    @Test
    fun `a sheet keeps the limits of columns and cells`() {
        val sheet = CsvTable.sheet(
            "a,b,c\n1,2,3\n4,5\n6,7,8\n",
            cellLimit = 4,
            columnLimit = 2,
        )
        assertEquals(3, sheet.columns)
        assertEquals(
            listOf(listOf("a", "b"), listOf("1", "2")),
            sheet.rows,
        )
    }

    /** A CSV file of 600 KB with 100 000 columns must not make a table of 100 000 columns on the UI thread. */
    @Test
    fun `a table shows a limited number of columns`() {
        val text = (1..100_000).joinToString(",") { "c$it" } + "\n" + "1\n".repeat(200)
        val file = myFixture
            .addFileToProject("data/wide.csv", text)
            .virtualFile
        val editor = CsvSplitEditorProvider().createEditor(project, file)
        try {
            val preview = (editor as com.intellij.openapi.fileEditor.TextEditorWithPreview).previewEditor as CsvPreviewEditor
            com.intellij.testFramework.PlatformTestUtil.waitWithEventsDispatching(
                "table not filled",
                { preview.shown.size == 201 },
                60,
            )
            val names = preview
                .shown
                .first()
            assertEquals(1_001, names.size)
            assertEquals("… 99000 more columns", names.last())
        } finally {
            com.intellij.openapi.util.Disposer.dispose(editor)
        }
    }

    @Test
    fun `a tsv file opens with a table beside the editor`() {
        val file = myFixture
            .addFileToProject(
                "data/users.tsv",
                "id\tname\n1\tAda\n2\tLin\n",
            )
            .virtualFile
        val provider = CsvSplitEditorProvider()
        assertTrue(provider.accept(project, file))
        val editor = provider.createEditor(project, file)
        try {
            val preview = (editor as com.intellij.openapi.fileEditor.TextEditorWithPreview).previewEditor as CsvPreviewEditor
            com.intellij.testFramework.PlatformTestUtil.waitWithEventsDispatching(
                "table not filled",
                { preview.shown.size == 3 },
                10,
            )
            assertEquals(
                listOf(
                    listOf("id", "name"),
                    listOf("1", "Ada"),
                    listOf("2", "Lin"),
                ),
                preview.shown,
            )
        } finally {
            com.intellij.openapi.util.Disposer.dispose(editor)
        }
    }

    @Test
    fun `blank lines are skipped and the delimiter is guessed`() {
        assertEquals(
            listOf(listOf("a", "b"), listOf("1", "2")),
            CsvTable.rows("a;b\n\n1;2\n\n"),
        )
    }

    @Test
    fun `other formats keep the plain editor`() {
        assertFalse(CsvSplitEditorProvider().accept(
            project,
            myFixture.addFileToProject("a.toml", "a = 1\n").virtualFile,
        ))
    }

    @Test
    fun `quote after leading spaces opens a quoted field`() {
        assertEquals(
            listOf(
                FoundToken(Cat.COL0, "a"),
                FoundToken(Cat.PUNCT, ","),
                FoundToken(Cat.COL1, " \"b,c\" "),
                FoundToken(Cat.PUNCT, ","),
                FoundToken(Cat.COL2, " d"),
                FoundToken(Cat.COL0, "e"),
                FoundToken(Cat.PUNCT, ","),
                FoundToken(Cat.COL1, "f \"g"),
            ),
            tokens("a.csv", "a, \"b,c\" , d\ne,f \"g\n"),
        )
    }

    @Test
    fun `quoted cells lose their quotes`() {
        assertEquals(
            listOf(
                listOf("a", "b,c", "say \"hi\""),
                listOf("two\nlines", "d"),
            ),
            CsvTable.rows("a,\"b,c\",\"say \"\"hi\"\"\"\n\"two\nlines\",d"),
        )
    }

    @Test
    fun `rows of a tsv file`() {
        assertEquals(
            listOf(
                listOf("id", "name", "note"),
                listOf("1", "Ada", ""),
                listOf("2", "", "x y"),
            ),
            CsvTable.rows("id\tname\tnote\n1\tAda\t\n2\t\tx y\n"),
        )
    }
}
