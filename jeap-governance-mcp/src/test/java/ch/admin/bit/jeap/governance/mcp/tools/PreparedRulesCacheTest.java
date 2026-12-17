package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.domain.score.ScoringRunCompletedEvent;
import ch.admin.bit.jeap.governance.domain.scheduler.SchedulerRunRepository;
import ch.admin.bit.jeap.governance.domain.scheduler.SchedulerRunTracker;
import ch.admin.bit.jeap.governance.reportdata.LastScoringRun;
import ch.admin.bit.jeap.governance.reportdata.ReportingRule;
import ch.admin.bit.jeap.governance.reportdata.ReportingRulesPreparation;
import ch.admin.bit.jeap.governance.reportdata.TrendPeriod;
import ch.admin.bit.jeap.mcp.McpToolException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static ch.admin.bit.jeap.governance.reportdata.ReportDataFixtures.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PreparedRulesCacheTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T09:00:00Z"), ZoneId.of("Europe/Zurich"));
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final Duration NONE = Duration.ZERO;
    private static final LocalDate FROM = TODAY.minusDays(29);

    private final ReportingRulesPreparation preparation = mock(ReportingRulesPreparation.class);
    private final SchedulerRunRepository schedulerRunRepository = mock(SchedulerRunRepository.class);
    private final ReportingRule ruleA = rule("rule-a", "Rule A", Duration.ZERO, TODAY, List.of(80));
    private PreparedRulesCache cache;

    @BeforeEach
    void setUp() {
        when(schedulerRunRepository.findLastRunDateTime(SchedulerRunTracker.SCORING_JOB_NAME))
                .thenReturn(Optional.of(LocalDateTime.of(2026, 12, 14, 3, 30)));
        when(preparation.prepareAllRules(FROM, TODAY)).thenReturn(List.of(ruleA));
        cache = new PreparedRulesCache(new RulesPreparationRunner(preparation), new LastScoringRun(schedulerRunRepository), new TrendPeriod(30),
                CLOCK, 5);
    }

    @AfterEach
    void tearDown() {
        cache.shutdown();
    }

    @Test
    void preparesOncePerScoringRun() {
        assertThat(cache.all(NONE)).containsExactly(ruleA);
        assertThat(cache.all(NONE)).containsExactly(ruleA);

        verify(preparation, times(1)).prepareAllRules(any(), any());
    }

    @Test
    void afterTheNextScoringRun_thePreviousDataIsServedWhileTheNewIsPrepared() throws Exception {
        cache.all(NONE);
        ReportingRule ruleB = rule("rule-b", "Rule B", Duration.ZERO, TODAY, List.of(70));
        CountDownLatch release = new CountDownLatch(1);
        when(preparation.prepareAllRules(FROM, TODAY)).thenAnswer(invocation -> {
            release.await(10, TimeUnit.SECONDS);
            return List.of(ruleB);
        });
        lastRunAt(LocalDateTime.of(2026, 12, 14, 9, 30));

        assertThat(cache.all(NONE)).containsExactly(ruleA);
        release.countDown();

        assertThat(waitForReady(cache)).containsExactly(ruleB);
        assertThat(cache.all(NONE)).containsExactly(ruleB);
        verify(preparation, times(2)).prepareAllRules(any(), any());
    }

    @Test
    void ifReady_neverStartsThePreparation() {
        assertThat(cache.ifReady()).isEmpty();
        verify(preparation, never()).prepareAllRules(any(), any());

        cache.all(NONE);

        assertThat(cache.ifReady()).contains(List.of(ruleA));
    }

    @Test
    void ifReady_isEmptyForAnotherScoringRun() {
        cache.all(NONE);
        lastRunAt(LocalDateTime.of(2026, 12, 14, 9, 30));

        assertThat(cache.ifReady()).isEmpty();
    }

    @Test
    void aScoringRunCompletedEvent_warmsTheCache_andTheNextCallFindsTheDataReady() throws Exception {
        lastRunAt(LocalDateTime.of(2026, 12, 14, 9, 30));
        OffsetDateTime scoredAt = LocalDateTime.of(2026, 12, 14, 9, 30).atZone(ZoneId.systemDefault()).toOffsetDateTime();

        cache.warmAfterScoringRun(new ScoringRunCompletedEvent(scoredAt));

        assertThat(waitForReady(cache)).containsExactly(ruleA);
        assertThat(cache.all(NONE)).containsExactly(ruleA);
        verify(preparation, times(1)).prepareAllRules(any(), any());
    }

    @Test
    void warmingAfterStartup_preparesTheData() throws Exception {
        cache.warmAfterStartup();

        assertThat(waitForReady(cache)).containsExactly(ruleA);
    }

    @Test
    void warming_swallowsAFailureToReadTheLastRun() {
        when(schedulerRunRepository.findLastRunDateTime(SchedulerRunTracker.SCORING_JOB_NAME))
                .thenThrow(new IllegalStateException("database down"));

        assertThatCode(cache::warmAfterStartup).doesNotThrowAnyException();
    }

    @Test
    void aReplicaStillReportingAnOlderRun_doesNotReplaceTheDataWarmedForTheNewRun() throws Exception {
        OffsetDateTime newer = LocalDateTime.of(2026, 12, 14, 9, 30).atZone(ZoneId.systemDefault()).toOffsetDateTime();
        cache.warmAfterScoringRun(new ScoringRunCompletedEvent(newer));
        waitForReady(cache);

        // The replica has not caught up: it still reports the run of 03:30
        assertThat(cache.all(NONE)).containsExactly(ruleA);
        assertThat(cache.ifReady()).contains(List.of(ruleA));
        verify(preparation, times(1)).prepareAllRules(any(), any());
    }

    @Test
    void aCallThatCannotWaitLongEnough_isToldToRetry_andTheNextCallFindsTheDataReady() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(preparation.prepareAllRules(FROM, TODAY)).thenAnswer(invocation -> {
            release.await(10, TimeUnit.SECONDS);
            return List.of(ruleA);
        });
        PreparedRulesCache impatient = new PreparedRulesCache(new RulesPreparationRunner(preparation),
                new LastScoringRun(schedulerRunRepository), new TrendPeriod(30), CLOCK, 0);
        try {
            assertThatThrownBy(() -> impatient.all(NONE)).isInstanceOfSatisfying(McpToolException.class,
                    e -> assertThat(e.getCode()).isEqualTo("SOURCE_UNAVAILABLE"));

            release.countDown();
            // The preparation went on in the background; the next call gets its result without preparing again
            assertThat(waitForReady(impatient)).containsExactly(ruleA);
            assertThat(impatient.all(NONE)).containsExactly(ruleA);
            verify(preparation, times(1)).prepareAllRules(any(), any());
        } finally {
            impatient.shutdown();
        }
    }

    @Test
    void timeAlreadySpentByTheCaller_shortensTheWait() {
        CountDownLatch never = new CountDownLatch(1);
        when(preparation.prepareAllRules(FROM, TODAY)).thenAnswer(invocation -> {
            never.await(10, TimeUnit.SECONDS);
            return List.of(ruleA);
        });
        try {
            long started = System.nanoTime();
            assertThatThrownBy(() -> cache.all(Duration.ofSeconds(5))).isInstanceOf(McpToolException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        } finally {
            never.countDown();
        }
    }

    @Test
    void aFailedPreparation_isReportedAndRetriedByTheNextCall() {
        when(preparation.prepareAllRules(FROM, TODAY))
                .thenThrow(new IllegalStateException("database down"))
                .thenReturn(List.of(ruleA));

        assertThatThrownBy(() -> cache.all(NONE)).isInstanceOfSatisfying(McpToolException.class,
                e -> assertThat(e.getCode()).isEqualTo("SOURCE_UNAVAILABLE"));
        assertThat(cache.all(NONE)).containsExactly(ruleA);
    }

    private void lastRunAt(LocalDateTime time) {
        when(schedulerRunRepository.findLastRunDateTime(SchedulerRunTracker.SCORING_JOB_NAME))
                .thenReturn(Optional.of(time));
    }

    private static List<ReportingRule> waitForReady(PreparedRulesCache cache) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            Optional<List<ReportingRule>> ready = cache.ifReady();
            if (ready.isPresent()) {
                return ready.get();
            }
            Thread.sleep(50);
        }
        throw new AssertionError("The rules were not prepared");
    }
}
