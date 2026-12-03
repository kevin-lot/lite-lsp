package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpace20
import com.pinterest.ktlint.rule.engine.core.api.prevLeaf
import com.pinterest.ktlint.ruleset.standard.rules.IndentationRule
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.LeafElement
import org.jetbrains.kotlin.psi.KtBinaryExpression

/**
 * ktlint's `standard:indent`, which it replaces (disabled in .editorconfig), but for the lines of an elvis jump from its
 * `?:` on: one indent less than ktlint's continuation, at the indent of the line the expression starts on ([Elvis]).
 */
class StandardIndentRule :
    Rule(
        ruleId = RuleId("lite:standard-indent"),
        about = LITE,
        visitorModifiers = IndentationRule().visitorModifiers,
        usesEditorConfigProperties = IndentationRule().usesEditorConfigProperties,
    ),
    RuleAutocorrectApproveHandler {
    private val delegate = IndentationRule()

    // the lines of jumps ktlint gave an indent for, in this file, by the node after their white space: reindenting replaces
    // the white space itself
    private val handled = HashSet<ASTNode>()

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        handled.clear()
        delegate.beforeFirstNode(editorConfig)
    }

    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        delegate.beforeVisitChildNodes(node, filter(node, emit))
    }

    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        delegate.afterVisitChildNodes(node, filter(node, emit))
        val jump = node.psi as? KtBinaryExpression ?: return
        if (!Elvis.isJump(jump)) return
        // the lines ktlint found right, at its continuation indent: one indent less
        val start = jump.operationReference.node.treePrev.startOffset
        spaces(node)
            .filter { it.startOffset >= start && it.treeNext !in handled && Elvis.jumpOf(it) == jump }
            .forEach { reindent(it, indentOf(it) - INDENT, emit) }
    }

    override fun afterLastNode() {
        delegate.afterLastNode()
    }

    /** ktlint's reports, but for a line of a jump: there, its indent less one level. */
    private fun filter(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ): (Int, String, Boolean) -> AutocorrectDecision {
        return { offset, message, canBeAutoCorrected ->
            val expected = EXPECTED.find(message)
            val space = expected?.let { spaceAt(node, offset) }
            if (space == null || Elvis.jumpOf(space) == null) {
                emit(offset, message, canBeAutoCorrected)
            } else {
                handled += space.treeNext
                reindent(space, expected.groupValues[1].toInt() - INDENT, emit)
                AutocorrectDecision.NO_AUTOCORRECT
            }
        }
    }

    private fun reindent(
        space: ASTNode,
        indent: Int,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val current = indentOf(space)
        if (current == indent || indent < 0) return
        val offset = space.startOffset + space.textLength - current
        emit(offset, "Unexpected indentation ($current) (should be $indent)", true).ifAutocorrectAllowed {
            (space as LeafElement).rawReplaceWithText(space.text.substringBeforeLast('\n') + "\n" + " ".repeat(indent))
        }
    }

    /** The white space holding the indent at [offset] of the file of [node]. */
    private fun spaceAt(
        node: ASTNode,
        offset: Int,
    ): ASTNode? {
        val leaf = node.psi.containingFile.findElementAt(offset)?.node ?: return null
        if (leaf.isWhiteSpace20 && leaf.text.contains('\n')) return leaf
        return leaf.prevLeaf?.takeIf { it.isWhiteSpace20 && it.text.contains('\n') && it.startOffset + it.textLength == offset }
    }

    private fun spaces(node: ASTNode): List<ASTNode> {
        val out = mutableListOf<ASTNode>()

        fun walk(n: ASTNode) {
            if (n.elementType == ElementType.WHITE_SPACE && n.text.contains('\n')) out += n
            n.getChildren(null).forEach(::walk)
        }
        walk(node)
        return out
    }

    private fun indentOf(space: ASTNode): Int = space.text.substringAfterLast('\n').length

    private companion object {
        const val INDENT = 4
        val EXPECTED = Regex("""^Unexpected indentation \(\d+\) \(should be (\d+)\)""")
    }
}
