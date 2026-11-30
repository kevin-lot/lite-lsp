package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.ruleset.standard.rules.ChainWrappingRule
import com.pinterest.ktlint.ruleset.standard.rules.StringTemplateIndentRule
import org.jetbrains.kotlin.com.intellij.lang.ASTNode

/** A standard rule run under the `lite` rule set, its reports passed through [keep]. */
abstract class StandardWrapper(
    id: String,
    private val delegate: Rule,
    visitorModifiers: Set<VisitorModifier> = delegate.visitorModifiers,
) : Rule(
        ruleId = RuleId(id),
        about = LITE,
        visitorModifiers = visitorModifiers,
        usesEditorConfigProperties = delegate.usesEditorConfigProperties,
    ),
    RuleAutocorrectApproveHandler {
    // the standard rules visit through the API that asks before a correction
    private val handler = delegate as RuleAutocorrectApproveHandler

    /** A report of the standard rule kept. */
    open fun keep(message: String): Boolean = true

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        delegate.beforeFirstNode(editorConfig)
    }

    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        handler.beforeVisitChildNodes(node, filter(emit))
    }

    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ) {
        handler.afterVisitChildNodes(node, filter(emit))
    }

    override fun afterLastNode() {
        delegate.afterLastNode()
    }

    private fun filter(
        emit: (offset: Int, errorMessage: String, canBeAutoCorrected: Boolean) -> AutocorrectDecision,
    ): (Int, String, Boolean) -> AutocorrectDecision {
        return { offset, message, canBeAutoCorrected ->
            if (keep(message)) emit(offset, message, canBeAutoCorrected) else AutocorrectDecision.NO_AUTOCORRECT
        }
    }
}

/** ktlint's `standard:chain-wrapping` (operators at the start or the end of a line), but for `?:`: an elvis jump ends a line with it. */
class StandardChainWrappingRule : StandardWrapper("lite:standard-chain-wrapping", ChainWrappingRule()) {
    override fun keep(message: String): Boolean = !message.contains("\"?:\"")
}

/** ktlint's `standard:string-template-indent`, which runs only alongside `standard:indent`: after its replacement. */
class StandardStringTemplateIndentRule :
    StandardWrapper(
        "lite:standard-string-template-indent",
        StringTemplateIndentRule(),
        setOf(
            VisitorModifier.RunAfterRule(
                RuleId("lite:standard-indent"),
                VisitorModifier.RunAfterRule.Mode.ONLY_WHEN_RUN_AFTER_RULE_IS_LOADED_AND_ENABLED,
            ),
        ),
    )
