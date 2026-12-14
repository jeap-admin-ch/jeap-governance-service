package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.ReportingRuleState;
import ch.admin.bit.jeap.governance.reportdata.RuleComment;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * The state of one rule for a component.
 *
 * @param ruleId           ID of the rule
 * @param name             name of the rule
 * @param state            OK: compliant, FAIL: non-compliant, PAUSED: temporarily exempted, DISABLED: exempted,
 *                         UNKNOWN: not determined
 * @param comment          first line of the rule's comment, plain text; {@code null} without a comment
 * @param details          the further lines of the comment, one item each
 * @param lastStatusChange when the state last changed; comment-only changes do not update it. A compliant
 *                         state that still carries an earlier violation (grace period) is the exception: the field
 *                         then moves with every evaluation, so it is the last evaluation, not a state change
 */
public record RuleStateEntry(String ruleId,
                             String name,
                             String state,
                             String comment,
                             List<String> details,
                             OffsetDateTime lastStatusChange) {

    static RuleStateEntry of(ReportingRuleState ruleState, ZoneId zone) {
        RuleComment comment = RuleComment.of(ruleState.stateComment());
        return new RuleStateEntry(ruleState.ruleId(), ruleState.label(),
                ruleState.state() == null ? "UNKNOWN" : ruleState.state().name(),
                comment.summary(), comment.details(),
                ruleState.modifiedAt() == null ? null : ruleState.modifiedAt().withZoneSameInstant(zone).toOffsetDateTime());
    }
}
