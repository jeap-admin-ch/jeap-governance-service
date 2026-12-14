package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.Exemption;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.Parameter;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * What {@code explain_violation} returns: the state of one rule for one component, together with everything the rule
 * says about it.
 *
 * @param state              OK, FAIL, PAUSED, DISABLED, or NOT_EVALUATED if the rule has no state for the component
 * @param comment            first line of the rule's comment for the component; {@code null} without a comment
 * @param details            the further lines of the comment, one finding each
 * @param lastStatusChange   when the state last changed; for a compliant state still carrying an earlier violation (grace period) the
 *                           last evaluation instead
 * @param nonCompliantSince  the day since which the component has been non-compliant, if it is
 * @param explanation        the rule's explanation, Markdown shipped with the rule: what it checks and how to comply
 * @param parameters         the configured rule parameters
 * @param exemptions         the exemptions of the rule that name this component
 * @param gracePeriod        the grace period of a violation that is still within it, otherwise {@code null}
 * @param guidance           what the state means for the component and what to do next
 */
public record ViolationExplanation(String system,
                                   String component,
                                   String ruleId,
                                   String ruleName,
                                   boolean ruleActive,
                                   String state,
                                   String comment,
                                   List<String> details,
                                   OffsetDateTime lastStatusChange,
                                   LocalDate nonCompliantSince,
                                   String explanation,
                                   Integer ruleWeight,
                                   List<Parameter> parameters,
                                   List<Exemption> exemptions,
                                   GracePeriod gracePeriod,
                                   String guidance,
                                   Source source) {

    /**
     * @param violationDelay the violation grace period of the rule as ISO 8601 duration
     */
    public record GracePeriod(String violationDelay, OffsetDateTime violationDetectedAt,
                              OffsetDateTime gracePeriodEndsAt) {
    }
}
