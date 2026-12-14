package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.ReportingComponentScore;
import ch.admin.bit.jeap.governance.reportdata.ReportingRuleState;
import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;

import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/**
 * A component as returned by {@code get_component}.
 *
 * @param system     name of the system the component belongs to
 * @param name       name of the component
 * @param score      latest score in percent, {@code null} without a score
 * @param trend      trend of the score over the trend period
 * @param history    one score per scored day of the trend period, oldest first
 * @param ruleStates the state of every active rule evaluated for the component, sorted by rule ID
 */
public record ComponentDetails(String system,
                               String name,
                               Integer score,
                               TrendIndicator trend,
                               List<DailyScore> history,
                               List<RuleStateEntry> ruleStates,
                               Source source) {

    static ComponentDetails of(String system, ReportingComponentScore component, ZoneId zone, Source source) {
        return new ComponentDetails(system, component.getComponentName(), Scores.latest(component.getScores()),
                component.getScoringTrend(), Scores.history(component.getScores()),
                component.getRuleStates().stream()
                        .sorted(Comparator.comparing(ReportingRuleState::ruleId))
                        .map(ruleState -> RuleStateEntry.of(ruleState, zone))
                        .toList(),
                source);
    }
}
