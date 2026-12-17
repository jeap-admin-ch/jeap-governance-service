package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.domain.score.ScoringRunCompletedEvent;
import ch.admin.bit.jeap.governance.reportdata.LastScoringRun;
import ch.admin.bit.jeap.governance.reportdata.ReportingRule;
import ch.admin.bit.jeap.governance.reportdata.TrendPeriod;
import ch.admin.bit.jeap.mcp.McpToolException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static ch.admin.bit.jeap.governance.mcp.tools.ToolErrorCodes.SOURCE_UNAVAILABLE;

/**
 * The report data of all rules, prepared once per scoring run and day instead of once per call.
 * <p>
 * Preparing all rules reads the conformance rates, the non-compliant components and the grace periods of the whole
 * landscape, which takes longer than a tool call may. The data changes when a scoring run completes (on any node) and,
 * through the trend period, with the day, so it is prepared in the background, warmed after startup and after every
 * run completed on this node, and prepared anew by the first call that sees another run or day. Until the new data is
 * ready, calls get the previous data; only before the very first preparation has finished does a call wait for it, up
 * to the landscape query timeout. The preparation is not cancelled by that, so the next call finds it done.
 * <p>
 * The data is a snapshot of its scoring run: what depends on the time of the call, such as whether a grace period has
 * ended, has to be decided by the reader.
 */
@Slf4j
@Component
class PreparedRulesCache {

    private final RulesPreparationRunner rulesPreparation;
    private final LastScoringRun lastScoringRun;
    private final TrendPeriod trendPeriod;
    private final Clock clock;
    private final long waitSeconds;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "governance-mcp-rules-cache");
        thread.setDaemon(true);
        return thread;
    });

    /** The newest preparation asked for, finished or not. */
    private Entry entry;
    /** The newest finished preparation. */
    private Prepared prepared;

    @Autowired
    PreparedRulesCache(RulesPreparationRunner rulesPreparation, LastScoringRun lastScoringRun, TrendPeriod trendPeriod,
                       @Value("${" + QueryTimeouts.LANDSCAPE_PROPERTY + ":" + QueryTimeouts.LANDSCAPE_DEFAULT_SECONDS + "}")
                       long landscapeQueryTimeoutSeconds) {
        this(rulesPreparation, lastScoringRun, trendPeriod, Clock.systemDefaultZone(), landscapeQueryTimeoutSeconds);
    }

    PreparedRulesCache(RulesPreparationRunner rulesPreparation, LastScoringRun lastScoringRun, TrendPeriod trendPeriod,
                       Clock clock, long waitSeconds) {
        this.rulesPreparation = rulesPreparation;
        this.lastScoringRun = lastScoringRun;
        this.trendPeriod = trendPeriod;
        this.clock = clock;
        this.waitSeconds = waitSeconds;
    }

    /**
     * The prepared rules of the current scoring run and day, or the previous ones while those are being prepared. Only
     * if none were ever prepared does it wait for them.
     *
     * @param spent the time of the caller's own time budget already used up, which the wait is shortened by
     * @throws McpToolException {@code SOURCE_UNAVAILABLE} if they are not ready in time; they keep being prepared
     */
    List<ReportingRule> all(Duration spent) {
        Key key = readKey();
        CompletableFuture<List<ReportingRule>> future;
        synchronized (this) {
            Entry requested = request(key);
            if (requested.future().isDone() && !requested.future().isCompletedExceptionally()) {
                return requested.future().join();
            }
            if (prepared != null) {
                return prepared.rules();
            }
            future = requested.future();
        }
        try {
            long remainingNanos = Math.max(0, TimeUnit.SECONDS.toNanos(waitSeconds) - spent.toNanos());
            return future.get(remainingNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException | CancellationException e) {
            throw new McpToolException(SOURCE_UNAVAILABLE,
                    "The rule data is still being prepared. Try again in a minute.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpToolException(SOURCE_UNAVAILABLE, "The call was interrupted. The call can be retried.");
        } catch (ExecutionException e) {
            throw new McpToolException(SOURCE_UNAVAILABLE,
                    "The governance data is currently not available. The call can be retried later.");
        }
    }

    /**
     * The prepared rules of the current scoring run and day if they are ready; never starts or waits for the
     * preparation, so a call for a single rule does not cause the heavy read of all.
     */
    Optional<List<ReportingRule>> ifReady() {
        Key key = readKey();
        synchronized (this) {
            // A replica lagging behind reports an older run than the one prepared: the prepared data is the newer
            if (entry == null || key.isAfter(entry.key())) {
                return Optional.empty();
            }
            CompletableFuture<List<ReportingRule>> future = entry.future();
            return future.isDone() && !future.isCompletedExceptionally() ? Optional.of(future.join()) : Optional.empty();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void warmAfterStartup() {
        warm(this::readKey);
    }

    @TransactionalEventListener(fallbackExecution = true)
    void warmAfterScoringRun(ScoringRunCompletedEvent event) {
        warm(() -> new Key(LocalDate.now(clock), event.scoredAt()));
    }

    private void warm(Supplier<Key> key) {
        try {
            Key warmKey = key.get();
            synchronized (this) {
                request(warmKey);
            }
        } catch (RuntimeException e) {
            log.warn("Could not start preparing the rule data of the MCP tools", e);
        }
    }

    /** The key of the scoring run and day as the database reports it, read outside of any lock. */
    private Key readKey() {
        return new Key(LocalDate.now(clock), lastScoringRun.completedAt().orElse(null));
    }

    /** The preparation for the key, or for a newer one already asked for; starts one if there is none or it failed. */
    private synchronized Entry request(Key key) {
        if (entry == null || key.isAfter(entry.key())
                || (!entry.key().isAfter(key) && entry.future().isCompletedExceptionally())) {
            entry = start(key);
        }
        return entry;
    }

    private Entry start(Key key) {
        CompletableFuture<List<ReportingRule>> future = new CompletableFuture<>();
        Entry started = new Entry(key, future);
        executor.execute(() -> {
            if (isSuperseded(started)) {
                future.cancel(false);
                return;
            }
            try {
                LocalDate today = key.day();
                List<ReportingRule> rules = rulesPreparation.prepareAllRules(trendPeriod.fromDay(today), today);
                synchronized (this) {
                    if (prepared == null || key.isAfter(prepared.key())) {
                        prepared = new Prepared(key, rules);
                    }
                }
                future.complete(rules);
            } catch (RuntimeException e) {
                log.warn("Preparing the rule data of the MCP tools failed", e);
                future.completeExceptionally(e);
            }
        });
        return started;
    }

    /** A waiting preparation is skipped once a newer one has been asked for, so a slow one does not delay it. */
    private synchronized boolean isSuperseded(Entry started) {
        return entry != started && entry != null && entry.key().isAfter(started.key());
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private record Key(LocalDate day, OffsetDateTime scoredAt) {

        boolean isAfter(Key other) {
            int byDay = day.compareTo(other.day);
            if (byDay != 0) {
                return byDay > 0;
            }
            if (scoredAt == null || other.scoredAt == null) {
                return scoredAt != null && other.scoredAt == null;
            }
            return scoredAt.toInstant().isAfter(other.scoredAt.toInstant());
        }
    }

    private record Entry(Key key, CompletableFuture<List<ReportingRule>> future) {
    }

    private record Prepared(Key key, List<ReportingRule> rules) {
    }
}
