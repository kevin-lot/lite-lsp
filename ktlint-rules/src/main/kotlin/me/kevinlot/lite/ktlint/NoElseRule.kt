package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtBreakExpression
import org.jetbrains.kotlin.psi.KtContinueExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtThrowExpression

/**
 * No `else` after an `if` used as a statement: the special case goes first and leaves (`return`, `continue`, `break`,
 * `throw`), the main path follows, one indent out. Corrected when the `if` branch already leaves; reported otherwise.
 * An `if` whose value is used (`val x = if (a) b else c`, the last line of a lambda) keeps its `else`.
 */
class NoElseRule :
    Rule(ruleId = RuleId("lite:no-else"), about = LITE),
    RuleAutocorrectApproveHandler {
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val statement = node.psi as? KtIfExpression ?: return
        val elseKeyword = statement.elseKeyword ?: return
        val block = statement.parent as? KtBlockExpression ?: return
        if (block.parent is KtFunctionLiteral && block.statements.lastOrNull() == statement) return
        val leaves = leaves(statement.then)
        val message = if (leaves) MESSAGE else "$MESSAGE (the `if` branch does not leave: restructure it)"
        emit(elseKeyword.textOffset, message, leaves).ifAutocorrectAllowed {
            if (leaves) dropElse(statement)
        }
    }

    /** The branch ends with a `return`, `continue`, `break` or `throw`. */
    private fun leaves(branch: KtExpression?): Boolean {
        val last = (branch as? KtBlockExpression)?.statements?.lastOrNull() ?: branch
        return last is KtReturnExpression || last is KtContinueExpression || last is KtBreakExpression || last is KtThrowExpression
    }

    /** `if (a) { … return } else { b }` → `if (a) { … return }` / `b`, the `else` block's lines one indent out. */
    private fun dropElse(statement: KtIfExpression) {
        val otherwise = statement.`else` ?: return
        val then = statement.then ?: return
        val text = statement.containingFile.text
        val start = statement.textRange.startOffset
        val indent = text.substring(text.lastIndexOf('\n', start - 1) + 1).takeWhile { it == ' ' || it == '\t' }
        val body = otherwise as? KtBlockExpression
        val lines =
            if (body != null) {
                body.text.removePrefix("{").removeSuffix("}").trim('\n').trimEnd().lines().map { it.removePrefix("    ") }
            } else {
                listOf(indent + otherwise.text)
            }
        val head = text.substring(start, then.textRange.endOffset)
        val factory = KtPsiFactory(statement.project)
        val created = factory.createFunction("fun lite() {\n$indent$head\n${lines.joinToString("\n")}\n}").bodyBlockExpression ?: return
        // a function's block is parsed lazily, from the text of the file it was made in: parsed here, before it moves
        val statements = created.statements
        if (statements.isEmpty()) return
        val parent = statement.node.treeParent
        parent.addChildren(statements.first().node, statements.last().node.treeNext, statement.node)
        parent.removeChild(statement.node)
    }

    private companion object {
        const val MESSAGE = "No `else` after an `if` statement: leave early in the `if` branch, then the main path"
    }
}
