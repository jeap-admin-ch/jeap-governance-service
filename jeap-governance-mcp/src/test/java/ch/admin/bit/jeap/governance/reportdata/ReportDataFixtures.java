package ch.admin.bit.jeap.governance.reportdata;

import ch.admin.bit.jeap.governance.domain.ComponentType;
import ch.admin.bit.jeap.governance.domain.System;
import ch.admin.bit.jeap.governance.domain.SystemComponent;
import ch.admin.bit.jeap.governance.domain.rule.RuleConformanceRate;
import ch.admin.bit.jeap.governance.domain.rule.State;
import ch.admin.bit.jeap.governance.domain.score.ComponentScore;
import ch.admin.bit.jeap.governance.domain.score.SystemScore;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds real report data for tests outside this package: the objects of the report data have no public constructors,
 * as only the preparation creates them.
 */
public final class ReportDataFixtures {

    private ReportDataFixtures() {
    }

    public static ReportingRuleState ruleState(String ruleId, String label, State state, String comment,
                                               ZonedDateTime modifiedAt) {
        return new ReportingRuleState(ruleId, label, state, comment, modifiedAt);
    }

    /**
     * @param scores one score per day, the last on {@code today}, one day apart going back
     */
    public static ReportingComponentScore component(String name, LocalDate today, List<Integer> scores,
                                                    List<ReportingRuleState> ruleStates) {
        SystemComponent component = SystemComponent.builder().name(name).type(ComponentType.BACKEND_SERVICE).build();
        ReportingComponentScore result = new ReportingComponentScore(name, ruleStates);
        for (int i = 0; i < scores.size(); i++) {
            result.addScore(ComponentScore.builder().systemComponent(component).score(scores.get(i))
                    .day(today.minusDays(scores.size() - 1L - i)).build());
        }
        return result;
    }

    public static ReportingSystemScore system(String name, LocalDate today, List<Integer> scores,
                                              ReportingComponentScore... components) {
        Map<Long, ReportingComponentScore> byId = new LinkedHashMap<>();
        long id = 1;
        for (ReportingComponentScore component : components) {
            byId.put(id++, component);
        }
        System system = System.builder().name(name).systemComponents(List.of()).aliases(Set.of()).build();
        ReportingSystemScore result = new ReportingSystemScore(name, byId);
        for (int i = 0; i < scores.size(); i++) {
            result.addScore(SystemScore.builder().system(system).score(scores.get(i))
                    .day(today.minusDays(scores.size() - 1L - i)).build());
        }
        return result;
    }

    public static ReportingRule rule(String ruleId, String name, Duration violationDelay, LocalDate today,
                                     List<Integer> conformanceRates) {
        ReportingRule rule = new ReportingRule(ruleId, name, violationDelay);
        for (int i = 0; i < conformanceRates.size(); i++) {
            rule.addConformanceRate(RuleConformanceRate.builder().ruleId(ruleId)
                    .conformanceRate(conformanceRates.get(i)).day(today.minusDays(conformanceRates.size() - 1L - i)).build());
        }
        return rule;
    }

    public static void systemConformance(ReportingRule rule, String system, int rate) {
        rule.addSystemConformanceRate(system, rate);
    }

    public static void nonCompliant(ReportingRule rule, String system, String component, ZonedDateTime since) {
        rule.addNonCompliantComponent(system, component, since);
    }

    public static void gracePeriod(ReportingRule rule, String system, String component, String comment,
                                   ZonedDateTime detectedAt, ZonedDateTime endsAt) {
        rule.addGracePeriodComponent(system, component, comment, detectedAt, endsAt);
    }

}
