package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;

import java.math.BigDecimal;

/**
 * A rule as listed by {@code find_rules}. An inactive rule carries its name only.
 *
 * @param ruleId          ID of the rule
 * @param name            name of the rule
 * @param active          whether the instance activates the rule
 * @param weight          weight of the rule in the scoring
 * @param share           nominal share of the rule in the total weight of all active rules, in percent
 * @param conformanceRate latest conformance rate in percent, {@code null} without one
 * @param trend           trend of the conformance rate over the trend period
 * @param exemptionCount  number of component exemptions of the rule in force, expired ones not counted
 */
public record RuleSummary(String ruleId,
                          String name,
                          boolean active,
                          Integer weight,
                          BigDecimal share,
                          Integer conformanceRate,
                          TrendIndicator trend,
                          Integer exemptionCount) {
}
