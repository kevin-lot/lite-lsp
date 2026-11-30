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
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtWhenExpression

/**
 * A function's expression body fits on one line (`fun f(): Int = 1`); otherwise it is a block with a `return`. A `when`
 * and the body of a test (a backtick name starting with `test `) may run over several lines, as long as they start on
 * the line of the `=`. Corrected when the function declares its return type, or is a test (which returns nothing: the
 * block holds the call); reported only otherwise, the type a `return` needs being unknown.
 *
 * One form for one body: a body that fits on the line of its `=` moves there, and a block of a single `return x` (a
 * function that declares its type) or a test's block of a single call becomes `= x` when that form is allowed.
 */
class ExpressionBodyRule :
    Rule(
        ruleId = RuleId("lite:expression-body"),
        about = LITE,
        usesEditorConfigProperties = setOf(MAX_LINE_LENGTH_PROPERTY),
    ),
    RuleAutocorrectApproveHandler {
    private var maxLineLength = MAX_LINE_LENGTH_PROPERTY_OFF

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        maxLineLength = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    // after the children: the body is replaced once ktlint and the other rules are done with it
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        if (node.elementType != ElementType.FUN) return
        val function = node.psi as? KtNamedFunction ?: return
        val test = function.name.orEmpty().startsWith("test ") && function.typeReference == null
        val block = function.bodyBlockExpression
        if (block != null) return checkBlock(function, block, test, emit)
        val eq = function.equalsToken ?: return
        val body = function.bodyExpression ?: return
        val text = function.containingFile.text
        val onEqLine = !text.substring(eq.textRange.endOffset, body.textOffset).contains('\n')
        if (onEqLine && fitsAsExpression(function, eq.textOffset, body, test)) return
        if (!onEqLine && fitsAsExpression(function, eq.textOffset, body, test)) {
            emit(eq.textOffset, TO_EQ_LINE, true).ifAutocorrectAllowed { toExpression(function, start(eq.node), body) }
            return
        }
        val correctable = function.typeReference != null || test
        val message = if (correctable) MESSAGE else "$MESSAGE (declare its return type to have it corrected)"
        emit(eq.textOffset, message, correctable).ifAutocorrectAllowed {
            if (correctable) toBlock(function, withReturn = !test)
        }
    }

    /** A block that would be allowed as an expression body becomes one. */
    private fun checkBlock(
        function: KtNamedFunction,
        block: KtBlockExpression,
        test: Boolean,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val expression = singleExpression(block, test, function.typeReference != null) ?: return
        if (!fitsAsExpression(function, block.textOffset, expression, test, block.textRange.endOffset)) return
        emit(block.textOffset, TO_EXPRESSION, true).ifAutocorrectAllowed { toExpression(function, start(block.node), expression) }
    }

    /** What a block of one statement gives as an expression body: `return x` of a typed function, a test's call. */
    private fun singleExpression(
        block: KtBlockExpression,
        test: Boolean,
        typed: Boolean,
    ): KtExpression? {
        if (PsiTreeUtil.getChildOfType(block, PsiComment::class.java) != null) return null
        val statement = block.statements.singleOrNull() ?: return null
        val expression = if (typed) returned(statement) else statement.takeIf { test && isCall(it) }
        // a `return` inside would not compile in an expression body
        if (expression == null || PsiTreeUtil.findChildOfType(expression, KtReturnExpression::class.java) != null) return null
        return expression
    }

    private fun returned(statement: KtExpression): KtExpression? {
        return (statement as? KtReturnExpression)?.takeIf { it.getLabelName() == null }?.returnedExpression
    }

    private fun isCall(statement: KtExpression): Boolean {
        return statement is KtCallExpression || statement is KtQualifiedExpression || statement is KtWhenExpression
    }

    /**
     * `fun f(): T = x`, the signature ending at [signatureEnd] and the body at [bodyEnd], fits on the line of the
     * signature; over several lines, only a `when` or a test, its first line within the length.
     */
    private fun fitsAsExpression(
        function: KtNamedFunction,
        signatureEnd: Int,
        expression: KtExpression,
        test: Boolean,
        bodyEnd: Int = expression.textRange.endOffset,
    ): Boolean {
        val lines = expression.text.contains('\n')
        if (lines && !test && expression !is KtWhenExpression) return false
        if (maxLineLength == MAX_LINE_LENGTH_PROPERTY_OFF) return true
        val text = function.containingFile.text
        val lineStart = text.lastIndexOf('\n', signatureEnd - 1) + 1
        val after = if (lines) "" else text.substring(bodyEnd, text.indexOf('\n', bodyEnd).let { if (it < 0) text.length else it })
        val line = text.substring(lineStart, signatureEnd).trimEnd() + " = " + expression.text.substringBefore('\n') + after
        return line.length <= maxLineLength
    }

    /** The first node a new body replaces: the space before [node], else [node]. */
    private fun start(node: ASTNode): ASTNode = node.treePrev?.takeIf { it.elementType == ElementType.WHITE_SPACE } ?: node

    /** The body from [first] on → ` = x`, on the line of the signature, the following lines of `x` one indent out. */
    private fun toExpression(
        function: KtNamedFunction,
        first: ASTNode,
        expression: KtExpression,
    ) {
        val lines = expression.text.lines()
        val rest = lines.drop(1).map { it.removePrefix("    ") }
        val factory = KtPsiFactory(function.project)
        val created = factory.createFunction("fun lite() = " + (listOf(lines.first()) + rest).joinToString("\n"))
        val eq = created.equalsToken ?: return
        graft(function, first, start(eq.node))
    }

    /** `fun f(): T = x` → `fun f(): T {` / `return x` / `}`, the body one indent deeper. */
    private fun toBlock(
        function: KtNamedFunction,
        withReturn: Boolean,
    ) {
        val eq = function.equalsToken ?: return
        val body = function.bodyExpression ?: return
        val text = function.containingFile.text
        val lineStart = text.lastIndexOf('\n', function.textOffset - 1) + 1
        val indent = text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
        val onEqLine = !text.substring(eq.textRange.endOffset, body.textOffset).contains('\n')
        val lines = body.text.lines()
        // a body that started on the `=` line had its following lines one indent in: one more inside the block
        val rest = lines.drop(1).map { if (onEqLine && it.isNotBlank()) "    $it" else it }
        val statement = (if (withReturn) "return " else "") + (listOf(lines.first()) + rest).joinToString("\n")
        val factory = KtPsiFactory(function.project)
        val created = factory.createFunction("fun lite() {\n$indent    $statement\n$indent}").bodyBlockExpression ?: return
        // a function's block is parsed lazily, from the text of the file it was made in: parsed here, before it moves
        // into this file, or it would come out empty
        if (created.statements.isEmpty()) return
        graft(function, start(eq.node), start(created.node))
    }

    /** Replaces the body of [function] from [first] to its end by the nodes of a made-up function from [created] on. */
    private fun graft(
        function: KtNamedFunction,
        first: ASTNode,
        created: ASTNode,
    ) {
        val kept = function.bodyExpression?.node?.treeNext
        function.node.removeRange(first, kept)
        function.node.addChildren(created, null, kept)
    }

    private companion object {
        const val MESSAGE = "Expression body does not fit on one line: use a block with a return"
        const val TO_EQ_LINE = "Expression body fits on the line of its `=`: move it there"
        const val TO_EXPRESSION = "A block of a single return (or a test's single call) that fits is an expression body"
    }
}
