package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.ReportingComponentScore;
import ch.admin.bit.jeap.governance.reportdata.ReportingSystemScore;
import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;

import java.util.Comparator;
import java.util.List;

/**
 * A system as returned by {@code get_system}.
 *
 * @param name       name of the system
 * @param score      latest score in percent, {@code null} without a score
 * @param trend      trend of the score over the trend period
 * @param history    one score per scored day of the trend period, oldest first
 * @param components the scored components, sorted by name
 */
public record SystemDetails(String name,
                            Integer score,
                            TrendIndicator trend,
                            List<DailyScore> history,
                            List<ComponentSummary> components,
                            Source source) {

    static SystemDetails of(ReportingSystemScore system, Source source) {
        return new SystemDetails(system.getSystemName(), Scores.latest(system.getScores()), system.getScoringTrend(),
                Scores.history(system.getScores()),
                system.getComponentScores().stream()
                        .sorted(Comparator.comparing(ReportingComponentScore::getComponentName))
                        .map(ComponentSummary::of)
                        .toList(),
                source);
    }
}
