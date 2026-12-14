package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.domain.rule.State;
import ch.admin.bit.jeap.governance.reportdata.ReportingComponentScore;
import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;

/**
 * A component as listed by {@code get_system}.
 *
 * @param name         name of the component
 * @param score        latest score in percent, {@code null} without a score
 * @param trend        trend of the score over the trend period
 * @param failingRules number of rules the component currently violates
 */
public record ComponentSummary(String name, Integer score, TrendIndicator trend, int failingRules) {

    static ComponentSummary of(ReportingComponentScore component) {
        int failing = (int) component.getRuleStates().stream().filter(rule -> rule.state() == State.FAIL).count();
        return new ComponentSummary(component.getComponentName(), Scores.latest(component.getScores()),
                component.getScoringTrend(), failing);
    }
}
