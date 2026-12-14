package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.ReportingSystemScore;
import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;

/**
 * A system as listed by {@code find_systems}.
 *
 * @param name           name of the system
 * @param score          latest score in percent, {@code null} without a score
 * @param trend          trend of the score over the trend period
 * @param componentCount number of scored components
 */
public record SystemSummary(String name, Integer score, TrendIndicator trend, int componentCount) {

    static SystemSummary of(ReportingSystemScore system) {
        return new SystemSummary(system.getSystemName(), Scores.latest(system.getScores()),
                system.getScoringTrend(), system.getComponentScores().size());
    }
}
