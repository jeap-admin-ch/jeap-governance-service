package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.domain.ComponentType;
import ch.admin.bit.jeap.governance.domain.System;
import ch.admin.bit.jeap.governance.domain.SystemComponent;
import ch.admin.bit.jeap.governance.domain.SystemReference;
import ch.admin.bit.jeap.governance.domain.SystemRepository;
import ch.admin.bit.jeap.governance.domain.rule.RuleComponentExemption;
import ch.admin.bit.jeap.governance.domain.rule.RuleDescription;
import ch.admin.bit.jeap.governance.domain.rule.RuleId;
import ch.admin.bit.jeap.governance.domain.rule.RuleRepository;
import ch.admin.bit.jeap.governance.domain.rule.State;
import ch.admin.bit.jeap.governance.domain.scheduler.SchedulerRunRepository;
import ch.admin.bit.jeap.governance.domain.scheduler.SchedulerRunTracker;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.ExemptionEffect;
import ch.admin.bit.jeap.governance.reportdata.LastScoringRun;
import ch.admin.bit.jeap.governance.reportdata.ReportingComponentScore;
import ch.admin.bit.jeap.governance.reportdata.ReportingRule;
import ch.admin.bit.jeap.governance.reportdata.ReportingRulesPreparation;
import ch.admin.bit.jeap.governance.reportdata.ReportingSystemScore;
import ch.admin.bit.jeap.governance.reportdata.ReportingSystemsPreparation;
import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;
import ch.admin.bit.jeap.governance.reportdata.TrendPeriod;
import ch.admin.bit.jeap.mcp.McpToolException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.component;
import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.gracePeriod;
import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.nonCompliant;
import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.rule;
import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.ruleState;
import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.system;
import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.systemConformance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The query logic on real report data: only the database-backed preparations and repositories are mocked.
 */
class GovernanceQueriesTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T09:00:00Z"), ZONE);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final LocalDate FROM = TODAY.minusDays(29);
    private static final LocalDateTime SCORED_AT = LocalDateTime.of(2026, 12, 14, 3, 30);
    private static final ZonedDateTime SINCE = ZonedDateTime.of(2026, 12, 10, 8, 0, 0, 0, ZoneOffset.UTC);

    private final ReportingSystemsPreparation systemsPreparation = mock(ReportingSystemsPreparation.class);
    private final ReportingRulesPreparation rulesPreparation = mock(ReportingRulesPreparation.class);
    private final RuleRepository ruleRepository = mock(RuleRepository.class);
    private final SystemRepository systemRepository = mock(SystemRepository.class);
    private final SchedulerRunRepository schedulerRunRepository = mock(SchedulerRunRepository.class);

    private PreparedRulesCache preparedRules;
    private GovernanceQueries queries;
    private ReportingSystemScore jme;
    private ReportingSystemScore billing;

    @AfterEach
    void tearDown() {
        preparedRules.shutdown();
    }

    @BeforeEach
    void setUp() {
        when(schedulerRunRepository.findLastRunDateTime(SchedulerRunTracker.SCORING_JOB_NAME))
                .thenReturn(Optional.of(SCORED_AT));
        LastScoringRun lastScoringRun = new LastScoringRun(schedulerRunRepository);
        TrendPeriod trendPeriod = new TrendPeriod(30);
        preparedRules = new PreparedRulesCache(new RulesPreparationRunner(rulesPreparation), lastScoringRun, trendPeriod, CLOCK, 5);
        queries = new GovernanceQueries(systemsPreparation, rulesPreparation, preparedRules, ruleRepository,
                systemRepository, lastScoringRun, trendPeriod, "governance", CLOCK);

        jme = system("jme", TODAY, List.of(80, 70, 65),
                component("jme-a-service", TODAY, List.of(90, 90, 90),
                        List.of(ruleState("rule-a", "Rule A", State.OK, null, SINCE))),
                component("jme-b-service", TODAY, List.of(40),
                        List.of(ruleState("rule-b", "Rule B", State.OK, null, SINCE),
                                ruleState("rule-a", "Rule A", State.FAIL, "Unprotected:\n'GET /a'\n\n'POST /b'", SINCE))));
        billing = system("billing", TODAY, List.of(100), component("billing-service", TODAY, List.of(100), List.of()));
        when(systemsPreparation.prepareAllSystemsScores(FROM, TODAY)).thenReturn(List.of(jme, billing));
        stubSystem(jme);
        stubSystem(billing);
        when(systemRepository.findAllSystemReferences()).thenReturn(List.of(reference("jme"), reference("billing")));
        when(systemRepository.findAll()).thenReturn(List.of(
                domainSystem("jme", "jme-a-service", "jme-b-service"), domainSystem("billing", "billing-service")));
    }

    @Test
    void findSystems_listsSortedByName_ignoringCase_andFiltersByNameAndComponent() {
        ResultPage<SystemSummary> all = queries.findSystems(null, null, 0, 50);

        assertThat(all.items()).extracting(SystemSummary::name).containsExactly("billing", "jme");
        assertThat(all.items().getLast()).isEqualTo(new SystemSummary("jme", 65, TrendIndicator.DOWN, 2));
        assertThat(all.total()).isEqualTo(2);
        assertThat(all.nextOffset()).isNull();
        assertThat(all.source().name()).isEqualTo("governance");
        assertThat(all.source().scoredAt()).isEqualTo(SCORED_AT.atZone(ZoneId.systemDefault()).toOffsetDateTime());
        assertThat(all.source().retrievedAt()).isEqualTo(OffsetDateTime.now(CLOCK));

        assertThat(queries.findSystems("JM", null, 0, 50).items()).extracting(SystemSummary::name).containsExactly("jme");
        assertThat(queries.findSystems(null, "BILLING-serv", 0, 50).items()).extracting(SystemSummary::name)
                .containsExactly("billing");
        assertThat(queries.findSystems("jme", "billing", 0, 50).items()).isEmpty();
    }

    @Test
    void findSystems_pages() {
        ResultPage<SystemSummary> first = queries.findSystems(null, null, 0, 1);
        ResultPage<SystemSummary> second = queries.findSystems(null, null, 1, 1);

        assertThat(first.items()).extracting(SystemSummary::name).containsExactly("billing");
        assertThat(first.nextOffset()).isEqualTo(1);
        assertThat(second.items()).extracting(SystemSummary::name).containsExactly("jme");
        assertThat(second.nextOffset()).isNull();
    }

    @Test
    void getSystem_ignoresTheCaseOfTheName_andCountsTheViolatedRules() {
        SystemDetails details = queries.getSystem("JME");

        assertThat(details.name()).isEqualTo("jme");
        assertThat(details.score()).isEqualTo(65);
        assertThat(details.history()).extracting(DailyScore::score).containsExactly(80, 70, 65);
        assertThat(details.components()).extracting(ComponentSummary::name).containsExactly("jme-a-service", "jme-b-service");
        assertThat(details.components()).extracting(ComponentSummary::failingRules).containsExactly(0, 1);
        verify(systemsPreparation, never()).prepareAllSystemsScores(any(), any());
    }

    @Test
    void getSystem_prefersTheSpellingAsGiven_andRejectsAnAmbiguousOne() {
        when(systemRepository.findAllSystemReferences()).thenReturn(List.of(reference("jme"), reference("JME")));
        ReportingSystemScore upper = system("JME", TODAY, List.of(50));
        stubSystem(upper);

        assertThat(queries.getSystem("jme").score()).isEqualTo(65);
        assertThat(queries.getSystem("JME").score()).isEqualTo(50);
        assertThatThrownBy(() -> queries.getSystem("Jme")).isInstanceOfSatisfying(McpToolException.class, e -> {
            assertThat(e.getCode()).isEqualTo(ToolErrorCodes.INVALID_PARAMETER);
            assertThat(e.getMessage()).contains("ambiguous", "JME, jme");
        });
    }

    @Test
    void getSystem_ofAnUnknownOrUnscoredSystem_isNotFound() {
        when(systemRepository.findAllSystemReferences()).thenReturn(List.of(reference("jme"), reference("unscored")));

        assertCode(() -> queries.getSystem("other"), ToolErrorCodes.SYSTEM_NOT_FOUND);
        assertCode(() -> queries.getSystem("unscored"), ToolErrorCodes.SYSTEM_NOT_FOUND);
    }

    @Test
    void getComponent_withoutASystem_preparesOnlyTheOwningSystem() {
        ComponentDetails details = queries.getComponent("JME-B-SERVICE", null);

        assertThat(details.system()).isEqualTo("jme");
        assertThat(details.name()).isEqualTo("jme-b-service");
        assertThat(details.score()).isEqualTo(40);
        assertThat(details.trend()).isEqualTo(TrendIndicator.UNKNOWN);
        assertThat(details.ruleStates()).extracting(RuleStateEntry::ruleId).containsExactly("rule-a", "rule-b");
        RuleStateEntry failing = details.ruleStates().getFirst();
        assertThat(failing.state()).isEqualTo("FAIL");
        assertThat(failing.comment()).isEqualTo("Unprotected:");
        assertThat(failing.details()).containsExactly("'GET /a'", "'POST /b'");
        assertThat(failing.lastStatusChange()).isEqualTo(SINCE.withZoneSameInstant(ZONE).toOffsetDateTime());
        verify(systemsPreparation, never()).prepareAllSystemsScores(any(), any());
    }

    @Test
    void getComponent_withASystem_mustBelongToIt() {
        assertThat(queries.getComponent("jme-a-service", "JME").score()).isEqualTo(90);

        assertCode(() -> queries.getComponent("billing-service", "jme"), ToolErrorCodes.COMPONENT_NOT_FOUND);
        assertCode(() -> queries.getComponent("jme-a-service", "other"), ToolErrorCodes.SYSTEM_NOT_FOUND);
    }

    @Test
    void getComponent_ofAnUnknownOrUnscoredComponent_isNotFound() {
        // Known to the model, but without a score: an ignored type has none
        when(systemRepository.findAll()).thenReturn(List.of(domainSystem("jme", "jme-a-service", "jme-gateway")));

        assertCode(() -> queries.getComponent("unknown", null), ToolErrorCodes.COMPONENT_NOT_FOUND);
        assertCode(() -> queries.getComponent("jme-gateway", null), ToolErrorCodes.COMPONENT_NOT_FOUND);
    }

    @Test
    void getComponent_withNamesDifferingInCaseOnly_prefersTheExactSpelling() {
        ReportingSystemScore other = system("other", TODAY, List.of(10),
                component("JME-A-Service", TODAY, List.of(10), List.of()));
        stubSystem(other);
        when(systemRepository.findAllSystemReferences()).thenReturn(List.of(reference("other")));
        when(systemRepository.findAll()).thenReturn(List.of(
                domainSystem("jme", "jme-a-service"), domainSystem("other", "JME-A-Service")));

        assertThat(queries.getComponent("jme-a-service", null).system()).isEqualTo("jme");
        assertThat(queries.getComponent("JME-A-Service", null).system()).isEqualTo("other");
        assertThatThrownBy(() -> queries.getComponent("Jme-A-Service", null))
                .isInstanceOfSatisfying(McpToolException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ToolErrorCodes.INVALID_PARAMETER);
                    assertThat(e.getMessage()).contains("ambiguous", "JME-A-Service, jme-a-service");
                });
    }

    @Test
    void findRules_summarizesActiveAndInactiveRules() {
        stubRules();

        ResultPage<RuleSummary> all = queries.findRules(null, false, 0, 50);

        assertThat(all.items()).extracting(RuleSummary::ruleId).containsExactly("inactive-rule", "rule-a", "rule-b");
        assertThat(all.items().get(0)).isEqualTo(new RuleSummary("inactive-rule", "Inactive", false, null, null, null, null, null));
        RuleSummary ruleA = all.items().get(1);
        assertThat(ruleA.weight()).isEqualTo(10);
        assertThat(ruleA.share()).isEqualByComparingTo("66.7");
        assertThat(ruleA.conformanceRate()).isEqualTo(60);
        assertThat(ruleA.trend()).isEqualTo(TrendIndicator.DOWN);
        assertThat(ruleA.exemptionCount()).as("the expired exemption does not count").isEqualTo(2);
        RuleSummary ruleB = all.items().get(2);
        assertThat(ruleB.conformanceRate()).as("not scored yet").isNull();
        assertThat(ruleB.trend()).isEqualTo(TrendIndicator.NO_DATA);
        assertThat(ruleB.exemptionCount()).isZero();
        assertThat(all.source().scoredAt()).isEqualTo(SCORED_AT.atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }

    @Test
    void findRules_filtersByIdAndName_andByActivation() {
        stubRules();

        assertThat(queries.findRules("RULE-A", false, 0, 50).items()).extracting(RuleSummary::ruleId).containsExactly("rule-a");
        assertThat(queries.findRules("inact", false, 0, 50).items()).extracting(RuleSummary::ruleId).containsExactly("inactive-rule");
        assertThat(queries.findRules(null, true, 0, 50).items()).extracting(RuleSummary::ruleId).containsExactly("rule-a", "rule-b");
        assertThat(queries.findRules(null, false, 2, 1).items()).extracting(RuleSummary::ruleId).containsExactly("rule-b");
    }

    @Test
    void getRule_resolvesTheIdIgnoringCase_andPreparesOnlyThatRule() {
        stubRules();

        RuleDetails details = queries.getRule("RULE-A", 0, 100);

        assertThat(details.ruleId()).isEqualTo("rule-a");
        assertThat(details.active()).isTrue();
        assertThat(details.explanation()).isEqualTo("Explains rule A");
        assertThat(details.weight()).isEqualTo(10);
        assertThat(details.violationDelay()).isEqualTo("PT0S");
        assertThat(details.gracePeriodConfigured()).isFalse();
        assertThat(details.parameters()).containsExactly(new RuleDetails.Parameter("a", "1"), new RuleDetails.Parameter("b", "2"));
        assertThat(details.exemptions()).extracting(e -> e.id() + ":" + e.effect()).containsExactly(
                // Sorted by component
                "e-expired:" + ExemptionEffect.EXPIRED, "e-permanent:" + ExemptionEffect.DISABLED, "e-paused:" + ExemptionEffect.PAUSED);
        assertThat(details.conformanceRate()).isEqualTo(60);
        assertThat(details.systems()).containsExactly(new RuleDetails.SystemConformance("billing", 100),
                new RuleDetails.SystemConformance("jme", 70));
        assertThat(details.nonCompliantComponents()).singleElement().satisfies(component -> {
            assertThat(component.system()).isEqualTo("jme");
            assertThat(component.component()).isEqualTo("jme-b-service");
            assertThat(component.since()).isEqualTo(LocalDate.of(2026, 12, 10));
        });
        assertThat(details.nextOffset()).isNull();
        verify(rulesPreparation, never()).prepareAllRules(any(), any());
    }

    @Test
    void getRule_usesThePreparedDataOfAllRules_whenItIsReady() {
        stubRules();
        // Warmed, as after startup or a completed scoring run
        preparedRules.all(java.time.Duration.ZERO);

        assertThat(queries.getRule("rule-a", 0, 100).conformanceRate()).isEqualTo(60);
        assertThat(queries.getRule("rule-b", 0, 100).gracePeriodComponents()).hasSize(1);

        verify(rulesPreparation, never()).prepareRule(any(), any(), any());
        verify(rulesPreparation, times(1)).prepareAllRules(any(), any());
    }

    @Test
    void getRule_withAGracePeriod_listsTheComponentsWithinIt() {
        stubRules();

        RuleDetails details = queries.getRule("rule-b", 0, 100);

        assertThat(details.gracePeriodConfigured()).isTrue();
        assertThat(details.violationDelay()).isEqualTo("PT168H");
        assertThat(details.gracePeriodComponents()).singleElement().satisfies(component -> {
            assertThat(component.component()).isEqualTo("jme-a-service");
            assertThat(component.comment()).isEqualTo("Outdated:");
            assertThat(component.details()).containsExactly("one");
            assertThat(component.violationDetectedAt()).isEqualTo(SINCE.withZoneSameInstant(ZONE).toOffsetDateTime());
            assertThat(component.gracePeriodEndsAt()).isEqualTo(SINCE.plusDays(7).withZoneSameInstant(ZONE).toOffsetDateTime());
        });
    }

    @Test
    void getRule_ofAnInactiveRule_carriesNameAndExplanationOnly() {
        stubRules();

        RuleDetails details = queries.getRule("inactive-rule", 3, 7);

        assertThat(details.active()).isFalse();
        assertThat(details.name()).isEqualTo("Inactive");
        assertThat(details.weight()).isNull();
        assertThat(details.nonCompliantComponents()).isEmpty();
        assertThat(details.nextOffset()).isNull();
        assertThat(details.offset()).isEqualTo(3);
        assertThat(details.limit()).isEqualTo(7);
    }

    @Test
    void getRule_pagesBothComponentLists() {
        stubRules();
        ReportingRule many = rule("rule-a", "Rule A", Duration.ZERO, TODAY, List.of(60));
        for (int i = 1; i <= 5; i++) {
            nonCompliant(many, "jme", "jme-" + i + "-service", SINCE);
        }
        when(rulesPreparation.prepareRule("rule-a", FROM, TODAY)).thenReturn(Optional.of(many));

        RuleDetails first = queries.getRule("rule-a", 0, 2);
        RuleDetails last = queries.getRule("rule-a", 4, 2);
        RuleDetails beyond = queries.getRule("rule-a", 9, 2);

        assertThat(first.nonCompliantComponents()).extracting(RuleDetails.NonCompliantComponent::component)
                .containsExactly("jme-1-service", "jme-2-service");
        assertThat(first.nonCompliantComponentsTotal()).isEqualTo(5);
        assertThat(first.nextOffset()).isEqualTo(2);
        assertThat(first.offset()).isZero();
        assertThat(first.limit()).isEqualTo(2);
        assertThat(last.nonCompliantComponents()).extracting(RuleDetails.NonCompliantComponent::component)
                .containsExactly("jme-5-service");
        assertThat(last.nextOffset()).isNull();
        assertThat(beyond.nonCompliantComponents()).isEmpty();
        assertThat(beyond.nextOffset()).isNull();
    }

    @Test
    void getRule_ofAnUnknownRule_isNotFound() {
        stubRules();

        assertCode(() -> queries.getRule("unknown", 0, 100), ToolErrorCodes.RULE_NOT_FOUND);
        verify(rulesPreparation, never()).prepareRule(anyString(), any(), any());
    }

    @Test
    void findSystems_withAFilter_preparesOnlyTheMatchingSystems() {
        queries.findSystems("jm", null, 0, 50);
        queries.findSystems(null, "billing", 0, 50);

        verify(systemsPreparation, never()).prepareAllSystemsScores(any(), any());
    }

    @Test
    void findRules_withAFilter_preparesOnlyTheMatchingRules() {
        stubRules();

        assertThat(queries.findRules("rule-b", false, 0, 50).items()).extracting(RuleSummary::ruleId).containsExactly("rule-b");
        assertThat(queries.findRules("inactive", false, 0, 50).items()).extracting(RuleSummary::ruleId).containsExactly("inactive-rule");

        verify(rulesPreparation, never()).prepareAllRules(any(), any());
        verify(rulesPreparation, never()).prepareRule(eq("rule-a"), any(), any());
    }

    @Test
    void findRules_withManyMatches_readsThePreparedDataOfAllRulesOnce() {
        List<String> ids = List.of("r1", "r2", "r3", "r4", "r5", "r6");
        when(ruleRepository.getKnownRules()).thenReturn(ids.stream()
                .map(id -> new RuleDescription(RuleId.of(id), id, null, true, 1, Duration.ZERO, Map.of(), List.of()))
                .toList());
        when(ruleRepository.getActiveRuleShares()).thenReturn(Map.of());
        when(rulesPreparation.prepareAllRules(FROM, TODAY)).thenReturn(ids.stream()
                .map(id -> rule(id, id, Duration.ZERO, TODAY, List.of(80)))
                .toList());

        assertThat(queries.findRules(null, true, 0, 50).items()).hasSize(6)
                .allSatisfy(summary -> assertThat(summary.conformanceRate()).isEqualTo(80));
        queries.findRules(null, true, 0, 50);

        verify(rulesPreparation, times(1)).prepareAllRules(FROM, TODAY);
        verify(rulesPreparation, never()).prepareRule(any(), any(), any());
    }

    @Test
    void getRule_dropsAPreparedGracePeriodThatHasEndedSinceTheScoringRun() {
        stubRules();
        ReportingRule ruleB = rule("rule-b", "Rule B", Duration.ofDays(7), TODAY, List.of());
        // Prepared before its end, which is now in the past
        gracePeriod(ruleB, "jme", "jme-a-service", "Outdated:\none", SINCE.minusDays(7), SINCE.minusDays(1));
        gracePeriod(ruleB, "jme", "jme-b-service", "Outdated:\none", SINCE, SINCE.plusDays(7));
        when(rulesPreparation.prepareAllRules(FROM, TODAY)).thenReturn(List.of(ruleB));
        preparedRules.all(Duration.ZERO);

        assertThat(queries.getRule("rule-b", 0, 100).gracePeriodComponents())
                .extracting(RuleDetails.GracePeriodComponent::component).containsExactly("jme-b-service");
    }

    @Test
    void getRule_prefersTheSpellingAsGiven_andRejectsAnAmbiguousOne() {
        when(ruleRepository.getKnownRules()).thenReturn(List.of(
                new RuleDescription(RuleId.of("Audit"), "Audit", null, false, null, null, Map.of(), List.of()),
                new RuleDescription(RuleId.of("audit"), "audit", null, false, null, null, Map.of(), List.of())));
        when(ruleRepository.getActiveRuleShares()).thenReturn(Map.of());

        assertThat(queries.getRule("audit", 0, 10).ruleId()).isEqualTo("audit");
        assertThat(queries.getRule("Audit", 0, 10).ruleId()).isEqualTo("Audit");
        assertCode(() -> queries.getRule("AUDIT", 0, 10), "INVALID_PARAMETER");
    }

    @Test
    void explainViolation_ofAFailingRule_combinesTheFindingWithTheRule() {
        stubRules();

        ViolationExplanation explanation = queries.explainViolation("jme-b-service", null, "RULE-A");

        assertThat(explanation.system()).isEqualTo("jme");
        assertThat(explanation.component()).isEqualTo("jme-b-service");
        assertThat(explanation.ruleId()).isEqualTo("rule-a");
        assertThat(explanation.state()).isEqualTo("FAIL");
        assertThat(explanation.comment()).isEqualTo("Unprotected:");
        assertThat(explanation.details()).containsExactly("'GET /a'", "'POST /b'");
        assertThat(explanation.nonCompliantSince()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(explanation.explanation()).isEqualTo("Explains rule A");
        assertThat(explanation.parameters()).containsExactly(new RuleDetails.Parameter("a", "1"), new RuleDetails.Parameter("b", "2"));
        assertThat(explanation.exemptions()).extracting(RuleDetails.Exemption::id).containsExactly("e-permanent");
        assertThat(explanation.gracePeriod()).isNull();
        assertThat(explanation.guidance()).contains("Fix the findings");
        assertThat(explanation.source().name()).isEqualTo("governance");
    }

    @Test
    void explainViolation_ofACompliantRule_saysThereIsNothingToFix() {
        stubRules();

        ViolationExplanation explanation = queries.explainViolation("jme-a-service", "jme", "rule-a");

        assertThat(explanation.state()).isEqualTo("OK");
        assertThat(explanation.nonCompliantSince()).isNull();
        assertThat(explanation.exemptions()).extracting(RuleDetails.Exemption::id).containsExactly("e-expired");
        assertThat(explanation.guidance()).contains("nothing to fix");
    }

    @Test
    void explainViolation_withinTheGracePeriod_reportsWhenItEnds() {
        stubRules();

        ViolationExplanation explanation = queries.explainViolation("jme-a-service", null, "rule-b");

        assertThat(explanation.gracePeriod()).isNotNull();
        assertThat(explanation.gracePeriod().violationDelay()).isEqualTo("PT168H");
        assertThat(explanation.gracePeriod().gracePeriodEndsAt())
                .isEqualTo(SINCE.plusDays(7).withZoneSameInstant(ZONE).toOffsetDateTime());
        assertThat(explanation.guidance()).contains("grace period")
                .contains(explanation.gracePeriod().gracePeriodEndsAt().toString());
    }

    @Test
    void explainViolation_afterTheGracePeriodEndedBeforeTheNextScoring_pointsToTheReevaluation() {
        stubRules();
        // The stored state is still OK with the finding, but the entry has dropped out of the grace period list
        ReportingRule expired = rule("rule-b", "Rule B", Duration.ofDays(7), TODAY, List.of());
        when(rulesPreparation.prepareRule("rule-b", FROM, TODAY)).thenReturn(Optional.of(expired));
        ReportingSystemScore pending = system("pending", TODAY, List.of(100),
                component("pending-service", TODAY, List.of(100),
                        List.of(ruleState("rule-b", "Rule B", State.OK, "Outdated:\none", SINCE))));
        stubSystem(pending);
        when(systemRepository.findAllSystemReferences()).thenReturn(List.of(reference("pending")));
        when(systemRepository.findAll()).thenReturn(List.of(domainSystem("pending", "pending-service")));

        ViolationExplanation explanation = queries.explainViolation("pending-service", "pending", "rule-b");

        assertThat(explanation.state()).isEqualTo("OK");
        assertThat(explanation.gracePeriod()).isNull();
        assertThat(explanation.guidance()).contains("grace period has ended", "next scoring run")
                .doesNotContain("nothing to fix");
    }

    @Test
    void explainViolation_listsOnlyExemptionsOfTheExactComponentName() {
        stubRules();
        ReportingSystemScore other = system("other", TODAY, List.of(100),
                component("JME-B-Service", TODAY, List.of(100), List.of()));
        stubSystem(other);
        when(systemRepository.findAllSystemReferences()).thenReturn(List.of(reference("other")));
        when(systemRepository.findAll()).thenReturn(List.of(domainSystem("other", "JME-B-Service")));

        ViolationExplanation explanation = queries.explainViolation("JME-B-Service", "other", "rule-a");

        // The exemption of rule-a names jme-b-service; scoring matches the name case-sensitively
        assertThat(explanation.exemptions()).isEmpty();
    }

    @Test
    void explainViolation_withoutAStateForTheRule_isNotEvaluated() {
        stubRules();

        ViolationExplanation explanation = queries.explainViolation("billing-service", null, "rule-a");

        assertThat(explanation.state()).isEqualTo("NOT_EVALUATED");
        assertThat(explanation.comment()).isNull();
        assertThat(explanation.details()).isEmpty();
        assertThat(explanation.guidance()).contains("no state");
    }

    @Test
    void explainViolation_ofAnInactiveRule_saysItIsNotEvaluated() {
        stubRules();

        ViolationExplanation explanation = queries.explainViolation("jme-a-service", null, "inactive-rule");

        assertThat(explanation.ruleActive()).isFalse();
        assertThat(explanation.guidance()).contains("not active");
    }

    @Test
    void explainViolation_ofAnUnknownComponentOrRule_isNotFound() {
        stubRules();

        assertCode(() -> queries.explainViolation("unknown", null, "rule-a"), "COMPONENT_NOT_FOUND");
        assertCode(() -> queries.explainViolation("jme-a-service", null, "unknown"), "RULE_NOT_FOUND");
    }

    @Test
    void withoutAScoringRun_scoredAtIsNull() {
        when(schedulerRunRepository.findLastRunDateTime(SchedulerRunTracker.SCORING_JOB_NAME)).thenReturn(Optional.empty());

        assertThat(queries.findSystems(null, null, 0, 50).source().scoredAt()).isNull();
    }

    private void stubSystem(ReportingSystemScore system) {
        when(systemsPreparation.prepareSystemScores(eq(system.getSystemName()), eq(FROM), eq(TODAY)))
                .thenReturn(Optional.of(system));
    }

    private void stubRules() {
        LocalDate future = TODAY.plusDays(30);
        when(ruleRepository.getKnownRules()).thenReturn(List.of(
                new RuleDescription(RuleId.of("inactive-rule"), "Inactive", "Explains inactive", false, null, null,
                        Map.of(), List.of()),
                new RuleDescription(RuleId.of("rule-a"), "Rule A", "Explains rule A", true, 10, Duration.ZERO,
                        Map.of("b", "2", "a", "1"),
                        List.of(new RuleComponentExemption("e-permanent", "jme-b-service", "r", null, Map.of()),
                                new RuleComponentExemption("e-paused", "jme-c-service", "r", future, Map.of()),
                                new RuleComponentExemption("e-expired", "jme-a-service", "r", LocalDate.of(2020, 1, 1), Map.of()))),
                new RuleDescription(RuleId.of("rule-b"), "Rule B", null, true, 5, Duration.ofDays(7), Map.of(), List.of())));
        when(ruleRepository.getActiveRuleShares()).thenReturn(Map.of(RuleId.of("rule-a"), new BigDecimal("66.7"),
                RuleId.of("rule-b"), new BigDecimal("33.3")));
        ReportingRule ruleA = rule("rule-a", "Rule A", Duration.ZERO, TODAY, List.of(80, 60));
        systemConformance(ruleA, "jme", 70);
        systemConformance(ruleA, "billing", 100);
        nonCompliant(ruleA, "jme", "jme-b-service", SINCE);
        ReportingRule ruleB = rule("rule-b", "Rule B", Duration.ofDays(7), TODAY, List.of());
        gracePeriod(ruleB, "jme", "jme-a-service", "Outdated:\none", SINCE, SINCE.plusDays(7));
        when(rulesPreparation.prepareAllRules(FROM, TODAY)).thenReturn(List.of(ruleA, ruleB));
        when(rulesPreparation.prepareRule("rule-a", FROM, TODAY)).thenReturn(Optional.of(ruleA));
        when(rulesPreparation.prepareRule("rule-b", FROM, TODAY)).thenReturn(Optional.of(ruleB));
    }

    private static SystemReference reference(String name) {
        return new SystemReference() {
            @Override
            public long getId() {
                return 1;
            }

            @Override
            public String getName() {
                return name;
            }
        };
    }

    private static System domainSystem(String name, String... components) {
        return System.builder().name(name).aliases(Set.of())
                .systemComponents(java.util.Arrays.stream(components)
                        .map(component -> SystemComponent.builder().name(component)
                                .type(component.endsWith("gateway") ? ComponentType.GATEWAY : ComponentType.BACKEND_SERVICE).build())
                        .toList())
                .build();
    }

    private static void assertCode(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(McpToolException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }
}
