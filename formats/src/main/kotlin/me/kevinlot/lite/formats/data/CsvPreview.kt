// CSV / TSV preview: the file as a table beside the editor, read with the lexer that colors it (same delimiter, same
// quotes).

package me.kevinlot.lite.formats.data

import com.intellij.openapi.editor.Document
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import javax.swing.JComponent
import javax.swing.JTable
import javax.swing.table.DefaultTableModel
import me.kevinlot.lite.core.EditorTypeId
import me.kevinlot.lite.core.LitePreviewEditor
import me.kevinlot.lite.core.LiteSplitEditorProvider
import me.kevinlot.lite.formats.Cat
import me.kevinlot.lite.formats.CsvFileType
import me.kevinlot.lite.formats.FmtToken

/** The table side: read again (off the UI thread) shortly after each change; the first line names the columns. */
class CsvPreviewEditor(
    file: VirtualFile,
    document: Document,
) : LitePreviewEditor<CsvSheet>(
    document,
    file,
    "Table",
) {
    private companion object {
        /** A wide file keeps fewer lines: 2 million cells of a few bytes stay small in memory. */
        const val MAX_CELLS = 2_000_000

        /** A table of 100 000 columns fills the memory and blocks the UI thread. */
        const val MAX_COLUMNS = 1_000
        const val MAX_ROWS = 20_000
        const val MEASURED_ROWS = 300
    }

    private val table = JBTable().apply {
        autoResizeMode = JTable.AUTO_RESIZE_OFF
        autoCreateRowSorter = true
        setShowGrid(true)
    }

    private val scroll = JBScrollPane(table).apply { border = JBUI.Borders.empty() }

    init {
        schedule()
    }

    /** For tests: the column names, then the lines shown. */
    internal val shown: List<List<String>>
        get() {
            return (
                listOf((0 until table.columnCount).map(table::getColumnName))
                + (0 until table.rowCount).map { row ->
                    (0 until table.columnCount).map { table.getValueAt(row, it).toString() }
                }
            )
        }

    override fun getComponent(): JComponent {
        return scroll
    }

    override fun getPreferredFocusedComponent(): JComponent {
        return table
    }

    override fun read(text: CharSequence): CsvSheet {
        return CsvTable.sheet(
            text,
            cellLimit = MAX_CELLS,
            columnLimit = MAX_COLUMNS,
            rowLimit = MAX_ROWS + 1,
        )
    }

    /** The cells of [page]; a last empty column tells how many columns are left out. */
    override fun show(page: CsvSheet) {
        val rows = page.rows
        val kept = rows.maxOfOrNull { it.size } ?: 0
        val header = rows
            .firstOrNull()
            .orEmpty()
        val names = (
            (0 until kept).map { header.getOrNull(it)?.takeIf(String::isNotBlank) ?: "${it + 1}" }
            + listOfNotNull("… ${page.columns - kept} more columns".takeIf { page.columns > kept })
        )
        val columns = names.size
        val body = rows
            .drop(1)
            .map { row -> Array<Any>(columns) { row.getOrNull(it).orEmpty() } }
        table.model = object : DefaultTableModel(
            body.toTypedArray(),
            names.toTypedArray(),
        ) {
            override fun isCellEditable(
                row: Int,
                column: Int,
            ): Boolean {
                return false
            }
        }
        fitColumns(names, body)
    }

    /** Each column as wide as its content, within limits: a long text does not push the others out of sight. */
    private fun fitColumns(
        names: List<String>,
        body: List<Array<Any>>,
    ) {
        val metrics = table.getFontMetrics(table.font)
        names.forEachIndexed { index, name ->
            val measured = body
                .asSequence()
                .take(MEASURED_ROWS)
                .map { it[index].toString() }
            val widest = (measured + name).maxOf(metrics::stringWidth)
            table.columnModel.getColumn(index).preferredWidth = (widest + JBUI.scale(18)).coerceIn(
                JBUI.scale(40),
                JBUI.scale(420),
            )
        }
    }
}

/**
 * The cells of a file that the table shows, and the number of [columns] of its widest line, cells left out included.
 */
class CsvSheet(
    val columns: Int,
    val rows: List<List<String>>,
)

/** CSV / TSV files open as editor + table (the toolbar switches to editor only / table only). */
class CsvSplitEditorProvider : LiteSplitEditorProvider(
    EditorTypeId("lite-csv-preview"),
    CsvFileType,
    "CSV",
    { _, file, document -> CsvPreviewEditor(file, document) },
)

object CsvTable {
    /** The cells of the first [limit] lines; a quoted cell loses its quotes, `""` in it is one quote. */
    fun rows(
        text: CharSequence,
        limit: Int = Int.MAX_VALUE,
    ): List<List<String>> {
        return sheet(text, rowLimit = limit).rows
    }

    /**
     * The cells of at most [rowLimit] lines and [columnLimit] columns. The lines stop after the one that brings the
     * cells to [cellLimit]: so a wide file keeps fewer lines, and the memory stays small.
     */
    fun sheet(
        text: CharSequence,
        cellLimit: Int = Int.MAX_VALUE,
        columnLimit: Int = Int.MAX_VALUE,
        rowLimit: Int = Int.MAX_VALUE,
    ): CsvSheet {
        val lexer = Csv.lexer()
        lexer.start(text)
        val rows = ArrayList<List<String>>()
        val row = ArrayList<String>()
        var cell: String? = null
        var cells = 0
        var columns = 0
        // The cells of the current line, the ones left out included
        var width = 0

        fun add(value: String) {
            if (width < columnLimit) row += value
            width++
        }

        fun endRow() {
            if (cell != null || width > 0) {
                add(cell.orEmpty())
                rows += ArrayList(row)
                cells += row.size
                columns = maxOf(columns, width)
            }
            row.clear()
            cell = null
            width = 0
        }

        fun full(): Boolean {
            return rows.size >= rowLimit || cells >= cellLimit
        }
        while (lexer.tokenType != null && !full()) {
            val token = text
                .subSequence(lexer.tokenStart, lexer.tokenEnd)
                .toString()
            when ((lexer.tokenType as? FmtToken)?.cat) {
                Cat.PUNCT -> {
                    add(cell.orEmpty())
                    cell = ""
                }
                null -> if (lexer.tokenType == TokenType.WHITE_SPACE) endRow()
                else -> cell = unquoted(token)
            }
            lexer.advance()
        }
        if (!full()) endRow()
        return CsvSheet(columns, rows)
    }

    private fun unquoted(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length < 2 || !trimmed.startsWith('"') || !trimmed.endsWith('"')) return raw
        return trimmed
            .substring(1, trimmed.length - 1)
            .replace("\"\"", "\"")
    }
}
