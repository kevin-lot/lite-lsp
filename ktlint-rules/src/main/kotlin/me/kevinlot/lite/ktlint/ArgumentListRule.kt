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
import com.pinterest.ktlint.rule.engine.core.api.remove
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceAfterMe
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtStringTemplateEntry
import org.jetbrains.kotlin.psi.KtValueArgumentList

/**
 * The arguments of a call: one per line before a lambda over several lines, so that the lambda lines up with them
 * (`find(` / `this,` / `) {` / … / `}`); otherwise on the line of the call when they fit there, joined if ktlint or a
 * hand wrapped them. A call inside a string is left as written.
 */
class ArgumentListRule :
    Rule(
        ruleId = RuleId("lite:argument-list"),
        about = LITE,
        usesEditorConfigProperties = setOf(MAX_LINE_LENGTH_PROPERTY),
        visitorModifiers =
            setOf(
                VisitorModifier.RunAfterRule(
                    RuleId("lite:standard-argument-list-wrapping"),
                    VisitorModifier.RunAfterRule.Mode.REGARDLESS_WHETHER_RUN_AFTER_RULE_IS_LOADED_OR_DISABLED,
                ),
            ),
    ),
    RuleAutocorrectApproveHandler {
    private var maxLineLength = MAX_LINE_LENGTH_PROPERTY_OFF

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        maxLineLength = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    // after the children: a call inside an argument is settled first
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val call = node.psi as? KtCallExpression ?: return
        // a call inside a string: left as written
        if (PsiTreeUtil.getParentOfType(call, KtStringTemplateEntry::class.java) != null) return
        val list = call.valueArgumentList ?: return
        if (list.arguments.isEmpty()) return
        val lambda = call.lambdaArguments.lastOrNull()
        if (lambda != null && lambda.text.contains('\n')) return wrap(list, emit)
        if (!list.text.contains('\n') || !joinable(list)) return
        emit(list.textOffset, JOIN, true).ifAutocorrectAllowed { join(list) }
    }

    /** One argument per line, and `)` on a line of its own. */
    private fun wrap(
        list: KtValueArgumentList,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        val parenthesis = list.rightParenthesis?.node ?: return
        val starts = list.arguments.map { it.node } + parenthesis
        if (starts.all { it.treePrev.isWhiteSpaceWithNewline20 }) return
        emit(list.textOffset, WRAP, true).ifAutocorrectAllowed {
            val text = list.containingFile.text
            val indent = text.substring(text.lastIndexOf('\n', list.textOffset - 1) + 1).takeWhile { it == ' ' || it == '\t' }
            list.arguments.forEach { it.node.upsertWhitespaceBeforeMe("\n$indent    ") }
            parenthesis.upsertWhitespaceBeforeMe("\n$indent")
        }
    }

    /** No comment, no argument over several lines, and `(a, b)` fits on the line of the `(`. */
    private fun joinable(list: KtValueArgumentList): Boolean {
        if (list.node.getChildren(null).any { it.psi is PsiComment }) return false
        val arguments = list.arguments.map { it.text }
        if (arguments.any { it.contains('\n') }) return false
        if (maxLineLength == MAX_LINE_LENGTH_PROPERTY_OFF) return true
        val text = list.containingFile.text
        val start = list.textOffset
        val end = list.textRange.endOffset
        val lineStart = text.lastIndexOf('\n', start - 1) + 1
        val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        val joined = arguments.joinToString(", ", "(", ")")
        return start - lineStart + joined.length + lineEnd - end <= maxLineLength
    }

    /** `(` / `a,` / `b,` / `)` → `(a, b)`. */
    private fun join(list: KtValueArgumentList) {
        val children = list.node.getChildren(null).toList()
        children.filter { it.isWhiteSpace20 }.forEach { it.remove() }
        val commas = list.node.getChildren(null).filter { it.elementType == ElementType.COMMA }
        commas.forEach { comma ->
            if (comma.treeNext?.elementType == ElementType.RPAR) return@forEach comma.remove()
            comma.upsertWhitespaceAfterMe(" ")
        }
    }

    private companion object {
        const val WRAP = "Arguments before a lambda over several lines: one per line"
        const val JOIN = "Arguments fit on the line of the call: join them"
    }
}
