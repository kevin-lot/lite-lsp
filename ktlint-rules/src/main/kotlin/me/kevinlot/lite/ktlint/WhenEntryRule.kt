package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY_OFF
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpace20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceAfterMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.LeafElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtWhenEntry
import org.jetbrains.kotlin.psi.KtWhenExpression

/**
 * One form for a branch of a `when`: a single expression on the line of its `->` when it fits there (`a -> b`);
 * otherwise a block (`a -> {` / … / `}`). A block of a single one-line expression that fits on the `->` line loses its
 * braces; an expression over several lines, or too long, gets them. The branches follow each other, no blank line
 * between them.
 */
class WhenEntryRule :
    Rule(
        ruleId = RuleId("lite:when-entry"),
        about = LITE,
        usesEditorConfigProperties = setOf(MAX_LINE_LENGTH_PROPERTY),
    ),
    RuleAutocorrectApproveHandler {
    private var maxLineLength = MAX_LINE_LENGTH_PROPERTY_OFF

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        maxLineLength = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    // after the children: a `when` inside a branch is settled first
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val whenExpression = node.psi as? KtWhenExpression
        if (whenExpression != null) return checkBlankLines(whenExpression, emit)
        val entry = node.psi as? KtWhenEntry ?: return
        val arrow = entry.arrow ?: return
        val expression = entry.expression ?: return
        if (expression is KtBlockExpression) return checkBlock(entry, arrow.node, expression, emit)
        val text = entry.containingFile.text
        val onArrowLine = !text.substring(arrow.textRange.endOffset, expression.textOffset).contains('\n')
        val fits = fitsOnArrowLine(text, arrow.node, expression)
        if (fits && onArrowLine) return
        if (fits) {
            emit(expression.textOffset, TO_ARROW_LINE, true).ifAutocorrectAllowed { arrow.node.upsertWhitespaceAfterMe(" ") }
            return
        }
        emit(expression.textOffset, TO_BLOCK, true).ifAutocorrectAllowed { toBlock(entry, arrow.node, expression, onArrowLine) }
    }

    /** No blank line before a branch but the first. */
    private fun checkBlankLines(
        whenExpression: KtWhenExpression,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        whenExpression.entries.drop(1).forEach { entry ->
            val space = entry.node.treePrev?.takeIf { it.isWhiteSpace20 && it.text.count { c -> c == '\n' } > 1 } ?: return@forEach
            emit(entry.textOffset, NO_BLANK_LINE, true).ifAutocorrectAllowed {
                (space as LeafElement).rawReplaceWithText("\n" + space.text.substringAfterLast('\n'))
            }
        }
    }

    /** A block of a single one-line expression that would fit on the `->` line loses its braces. */
    private fun checkBlock(
        entry: KtWhenEntry,
        arrow: ASTNode,
        block: KtBlockExpression,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        if (PsiTreeUtil.getChildOfType(block, PsiComment::class.java) != null) return
        val statement = block.statements.singleOrNull() ?: return
        if (statement is KtDeclaration || !fitsOnArrowLine(entry.containingFile.text, arrow, statement)) return
        emit(block.textOffset, TO_EXPRESSION, true).ifAutocorrectAllowed {
            val created = KtPsiFactory(entry.project).createExpression(statement.text)
            arrow.upsertWhitespaceAfterMe(" ")
            entry.node.replaceChild(block.node, created.node)
        }
    }

    /** [expression], on one line, would fit after the `->`. */
    private fun fitsOnArrowLine(
        text: String,
        arrow: ASTNode,
        expression: KtExpression,
    ): Boolean {
        if (expression.text.contains('\n')) return false
        if (maxLineLength == MAX_LINE_LENGTH_PROPERTY_OFF) return true
        val end = arrow.startOffset + arrow.textLength
        val lineStart = text.lastIndexOf('\n', end - 1) + 1
        return end - lineStart + 1 + expression.textLength <= maxLineLength
    }

    /** `a -> x` → `a -> {` / `x` / `}`, the lines of `x` one indent deeper. */
    private fun toBlock(
        entry: KtWhenEntry,
        arrow: ASTNode,
        expression: KtExpression,
        onArrowLine: Boolean,
    ) {
        val text = entry.containingFile.text
        val lineStart = text.lastIndexOf('\n', entry.textOffset - 1) + 1
        val indent = text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
        val lines = expression.text.lines()
        // an expression that started on the `->` line had its following lines one indent in: one more inside the block
        val rest = lines.drop(1).map { if (onArrowLine && it.isNotBlank()) "    $it" else it }
        val statement = (listOf(lines.first()) + rest).joinToString("\n")
        val factory = KtPsiFactory(entry.project)
        val created = factory.createFunction("fun lite() {\n$indent    $statement\n$indent}").bodyBlockExpression ?: return
        // a function's block is parsed lazily, from the text of the file it was made in: parsed here, before it moves
        if (created.statements.isEmpty()) return
        val space = arrow.treeNext?.takeIf { it.isWhiteSpace20 }
        if (space != null) entry.node.removeChild(space)
        arrow.upsertWhitespaceAfterMe(" ")
        entry.node.replaceChild(expression.node, created.node)
    }

    private companion object {
        const val TO_ARROW_LINE = "Branch fits on the line of its `->`: move it there"
        const val TO_BLOCK = "Branch does not fit on the line of its `->`: use a block"
        const val NO_BLANK_LINE = "No blank line between the branches of a `when`"
        const val TO_EXPRESSION = "Block of a single expression that fits on the line of its `->`: drop the braces"
    }
}
