package me.kevinlot.lite.ktlint

import com.pinterest.ktlint.cli.ruleset.core.api.RuleSetProviderV3
import com.pinterest.ktlint.rule.engine.core.api.RuleProvider
import com.pinterest.ktlint.rule.engine.core.api.RuleSetId

/** The rule set `lite`, found by ktlint through META-INF/services. */
class LiteRuleSetProvider : RuleSetProviderV3(RuleSetId("lite")) {
    override fun getRuleProviders(): Set<RuleProvider> {
        return setOf(
            RuleProvider { ExpressionBodyRule() },
            RuleProvider { ChainWrappingRule() },
            RuleProvider { NoElseRule() },
            RuleProvider { WhenEntryRule() },
            RuleProvider { BinaryExpressionRule() },
            RuleProvider { ArgumentListRule() },
            RuleProvider { StandardIndentRule() },
            RuleProvider { StandardArgumentListWrappingRule() },
            RuleProvider { StandardChainWrappingRule() },
            RuleProvider { StandardStringTemplateIndentRule() },
        )
    }
}
