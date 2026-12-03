package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.ElementType
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY_OFF
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpace20
import com.pinterest.ktlint.rule.engine.core.api.isWhiteSpaceWithNewline20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceAfterMe
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtExpression

/**
 * An expression of operators (`a && b`, `x == y`, `a ?: b`…) is on one line when it fits there, joined if ktlint or a
 * hand wrapped it. When it does not fit, ktlint puts one operand per line, but for an elvis: a jump, `?:` alone on its
 * line between its operands ([Elvis]).
 */
class BinaryExpressionRule :
    Rule(
        ruleId = RuleId("lite:binary-expression"),
        about = LITE,
        usesEditorConfigProperties = setOf(MAX_LINE_LENGTH_PROPERTY),
        visitorModifiers = RUN_AFTER,
    ),
    RuleAutocorrectApproveHandler {
    private var maxLineLength = MAX_LINE_LENGTH_PROPERTY_OFF

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        maxLineLength = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    // after the children: an expression inside an operand is settled first
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val binary = node.psi as? KtBinaryExpression ?: return
        if (!isOperator(binary) || (binary.parent as? KtBinaryExpression)?.let(::isOperator) == true) return
        val operators = operators(binary)
        val text = binary.containingFile.text
        val joined = joined(binary)
        if (joined != null && fits(text, binary, joined)) {
            if (!binary.text.contains('\n')) return
            emit(binary.textOffset, JOIN, true).ifAutocorrectAllowed {
                operators.forEach {
                    it.upsertWhitespaceBeforeMe(" ")
                    it.upsertWhitespaceAfterMe(" ")
                }
            }
            return
        }
        val indent = "\n" + lineIndent(text, binary.textOffset)
        operators
            .filter { it.elementType == ElementType.OPERATION_REFERENCE && it.text == "?:" }
            .filterNot { it.treePrev.isWhiteSpaceWithNewline20 && it.treeNext.isWhiteSpaceWithNewline20 }
            .forEach { operator ->
                emit(operator.startOffset, JUMP, true).ifAutocorrectAllowed {
                    operator.upsertWhitespaceBeforeMe(indent)
                    operator.upsertWhitespaceAfterMe(indent)
                }
            }
    }

    /** An operator, not an assignment (`=`, `+=`…), which ends a statement. */
    private fun isOperator(binary: KtBinaryExpression): Boolean = binary.operationToken !in KtTokens.ALL_ASSIGNMENTS

    /** The operators of the tree of [binary], in order. */
    private fun operators(binary: KtBinaryExpression): List<ASTNode> {
        val left = (binary.left as? KtBinaryExpression)?.takeIf(::isOperator)?.let(::operators).orEmpty()
        val right = (binary.right as? KtBinaryExpression)?.takeIf(::isOperator)?.let(::operators).orEmpty()
        return left + binary.operationReference.node + right
    }

    /** [expression] on one line, or null: an operand over several lines, or a comment. */
    private fun joined(expression: KtExpression?): String? {
        if (expression == null) return null
        val binary = expression as? KtBinaryExpression
        if (binary == null || !isOperator(binary)) return expression.text.takeIf { !it.contains('\n') }
        val comment = binary.node.getChildren(null).any { it.psi is PsiComment }
        if (comment) return null
        val left = joined(binary.left) ?: return null
        val right = joined(binary.right) ?: return null
        return "$left ${binary.operationReference.text} $right"
    }

    /**
     * [binary], written [joined], fits on the line it starts on, with what follows it there: a `)` that ktlint put on a
     * line of its own (`if (` / … / `) {`) comes back to that line.
     */
    private fun fits(
        text: String,
        binary: KtBinaryExpression,
        joined: String,
    ): Boolean {
        if (maxLineLength == MAX_LINE_LENGTH_PROPERTY_OFF) return true
        val start = binary.textOffset
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        return start - lineStart + joined.length + tail(text, binary.textRange.endOffset).length <= maxLineLength
    }

    /** The text after [end] up to the end of its line, or of the line of a `)` that follows on the next one. */
    private fun tail(
        text: String,
        end: Int,
    ): String {
        val rest = text.substring(end)
        val line = rest.substringBefore('\n')
        if (line.isNotBlank() || !rest.contains('\n')) return line
        val next = rest.trimStart()
        if (!next.startsWith(")")) return line
        return next.substringBefore('\n')
    }

    private fun lineIndent(
        text: String,
        offset: Int,
    ): String = text.substring(text.lastIndexOf('\n', offset - 1) + 1).takeWhile { it == ' ' || it == '\t' }

    private companion object {
        const val JOIN = "Expression fits on one line: join it"
        const val JUMP = "Elvis over several lines: `?:` alone on its line, between its operands"
        val RUN_AFTER =
            setOf("standard:binary-expression-wrapping", "standard:expression-operand-wrapping", "standard:wrapping")
                .map {
                    VisitorModifier.RunAfterRule(
                        RuleId(it),
                        VisitorModifier.RunAfterRule.Mode.REGARDLESS_WHETHER_RUN_AFTER_RULE_IS_LOADED_OR_DISABLED,
                    )
                }
                .toSet()
    }
}
