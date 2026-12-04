package me.kevinlot.lite.markdown

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil

/** The proofs of the Markdown findings of SECURITY-REPORT.md (domain "Markdown preview and links"). */
class MdSecurityTest : BasePlatformTestCase() {
    fun `test a huge diagram makes no huge image`() {
        val diagrams = mapOf(
            "long label" to "graph TD\n  A[\"${"x".repeat(3_000)}\"] --> B\n",
            "many messages" to "sequenceDiagram\n" + (1..800).joinToString("\n") { "  A->>B: m$it" } + "\n",
            "many slices" to "pie\n" + (1..800).joinToString("\n") { "  \"s$it\" : 1" } + "\n",
        )
        val style = DiagramStyle(UIUtil.getLabelFont(), java.awt.Color.BLACK, java.awt.Color.WHITE)
        for ((name, code) in diagrams) {
            val image = MdDiagram.paint(MdMermaid.parse(code)!!, style)?.image ?: continue
            val pixels = image.width.toLong() * image.height
            assertTrue("$name: ${image.width} x ${image.height}", pixels <= MAX_DIAGRAM_PIXELS)
        }
    }

    private companion object {
        /** 64 MB of RGB pixels. */
        const val MAX_DIAGRAM_PIXELS = 16_000_000L
    }
}
