package dev.agentichuddle.detekt

import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

class HuddleRuleSetProvider : RuleSetProvider {

    override val ruleSetId: RuleSetId = RuleSetId("huddle")

    override fun instance(): RuleSet = RuleSet(ruleSetId, listOf(::OneClassPerFileRule))
}
