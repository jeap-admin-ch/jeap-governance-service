package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.db.tx.RetryOnDatabaseFailover;
import ch.admin.bit.jeap.db.tx.TransactionalReadReplica;
import ch.admin.bit.jeap.governance.domain.SystemReference;
import ch.admin.bit.jeap.governance.domain.SystemRepository;
import ch.admin.bit.jeap.governance.domain.rule.RuleActivationState;
import ch.admin.bit.jeap.governance.domain.rule.RuleComponentExemption;
import ch.admin.bit.jeap.governance.domain.rule.RuleDescription;
import ch.admin.bit.jeap.governance.domain.rule.RuleId;
import ch.admin.bit.jeap.governance.domain.rule.RuleRepository;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.Exemption;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.ExemptionEffect;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.GracePeriodComponent;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.NonCompliantComponent;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.Parameter;
import ch.admin.bit.jeap.governance.mcp.tools.RuleDetails.SystemConformance;
import ch.admin.bit.jeap.governance.reportdata.LastScoringRun;
import ch.admin.bit.jeap.governance.reportdata.ReportingComponentScore;
import ch.admin.bit.jeap.governance.reportdata.ReportingRule;
import ch.admin.bit.jeap.governance.reportdata.ReportingRuleNonCompliantComponent;
import ch.admin.bit.jeap.governance.reportdata.ReportingRuleSystemConformanceRate;
import ch.admin.bit.jeap.governance.reportdata.ReportingRulesPreparation;
import ch.admin.bit.jeap.governance.reportdata.ReportingSystemScore;
import ch.admin.bit.jeap.governance.reportdata.ReportingSystemsPreparation;
import ch.admin.bit.jeap.governance.reportdata.RuleComment;
import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;
import ch.admin.bit.jeap.governance.reportdata.TrendPeriod;
import ch.admin.bit.jeap.mcp.McpToolException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static ch.admin.bit.jeap.governance.mcp.tools.ToolErrorCodes.COMPONENT_NOT_FOUND;
import static ch.admin.bit.jeap.governance.mcp.tools.ToolErrorCodes.INVALID_PARAMETER;
import static ch.admin.bit.jeap.governance.mcp.tools.ToolErrorCodes.RULE_NOT_FOUND;
import static ch.admin.bit.jeap.governance.mcp.tools.ToolErrorCodes.SYSTEM_NOT_FOUND;

/**
 * Read-only queries behind the tools, on the same report data as the docs API. Each query runs in one read-replica
 * transaction with a timeout, retried once after a database failover; the tools run on a separate thread of the MCP
 * starter, so everything lazily loaded has to be mapped inside it.
 */
@Component
public class GovernanceQueries {

    /** Up to this many matches are prepared one by one, more are prepared with one read of everything. */
    static final int NARROW_SEARCH_LIMIT = 5;

    private final ReportingSystemsPreparation systemsPreparation;
    private final ReportingRulesPreparation rulesPreparation;
    private final PreparedRulesCache preparedRules;
    private final RuleRepository ruleRepository;
    private final SystemRepository systemRepository;
    private final LastScoringRun lastScoringRun;
    private final TrendPeriod trendPeriod;
    private final String serverName;
    private final Clock clock;

    @Autowired
    public GovernanceQueries(ReportingSystemsPreparation systemsPreparation,
                             ReportingRulesPreparation rulesPreparation,
                             PreparedRulesCache preparedRules,
                             RuleRepository ruleRepository,
                             SystemRepository systemRepository,
                             LastScoringRun lastScoringRun,
                             TrendPeriod trendPeriod,
                             @Value("${spring.ai.mcp.server.name}") String serverName) {
        this(systemsPreparation, rulesPreparation, preparedRules, ruleRepository, systemRepository, lastScoringRun,
                trendPeriod, serverName, Clock.systemDefaultZone());
    }

    GovernanceQueries(ReportingSystemsPreparation systemsPreparation, ReportingRulesPreparation rulesPreparation,
                      PreparedRulesCache preparedRules, RuleRepository ruleRepository, SystemRepository systemRepository,
                      LastScoringRun lastScoringRun, TrendPeriod trendPeriod,
                      String serverName, Clock clock) {
        this.systemsPreparation = systemsPreparation;
        this.rulesPreparation = rulesPreparation;
        this.preparedRules = preparedRules;
        this.ruleRepository = ruleRepository;
        this.systemRepository = systemRepository;
        this.lastScoringRun = lastScoringRun;
        this.trendPeriod = trendPeriod;
        this.serverName = serverName;
        this.clock = clock;
    }

    @TransactionalReadReplica(timeoutString = QueryTimeouts.LANDSCAPE_READ_TIMEOUT_SECONDS)
    @RetryOnDatabaseFailover
    public ResultPage<SystemSummary> findSystems(String query, String componentName, long offset, int limit) {
        List<ReportingSystemScore> prepared = prepareSystemsMatching(query, componentName);
        List<SystemSummary> matching = prepared.stream()
                .filter(system -> containsIgnoreCase(system.getSystemName(), query))
                .filter(system -> componentName == null || system.getComponentScores().stream()
                        .anyMatch(component -> containsIgnoreCase(component.getComponentName(), componentName)))
                .sorted(Comparator.comparing(ReportingSystemScore::getSystemName, String.CASE_INSENSITIVE_ORDER))
                .map(SystemSummary::of)
                .toList();
        return ResultPage.of(matching, offset, limit, source());
    }

    /**
     * Prepares the report data of the systems that can match the filters, found from the system and component names
     * alone. Only a narrow search is prepared system by system; a broad one is cheaper as a single read of all.
     */
    private List<ReportingSystemScore> prepareSystemsMatching(String query, String componentName) {
        List<String> allNames = systemRepository.findAllSystemReferences().stream().map(SystemReference::getName).toList();
        Set<String> withComponent = componentName == null ? null : systemRepository.findAll().stream()
                .filter(system -> system.getSystemComponents().stream()
                        .anyMatch(component -> containsIgnoreCase(component.getName(), componentName)))
                .map(ch.admin.bit.jeap.governance.domain.System::getName)
                .collect(Collectors.toSet());
        List<String> candidates = allNames.stream()
                .filter(name -> containsIgnoreCase(name, query))
                .filter(name -> withComponent == null || withComponent.contains(name))
                .toList();
        if (candidates.size() > NARROW_SEARCH_LIMIT) {
            return allSystems();
        }
        LocalDate today = LocalDate.now(clock);
        return candidates.stream()
                .map(name -> systemsPreparation.prepareSystemScores(name, trendPeriod.fromDay(today), today))
                .flatMap(Optional::stream)
                .toList();
    }

    @TransactionalReadReplica(timeoutString = QueryTimeouts.READ_TIMEOUT_SECONDS)
    @RetryOnDatabaseFailover
    public SystemDetails getSystem(String system) {
        return SystemDetails.of(resolveSystem(system), source());
    }

    @TransactionalReadReplica(timeoutString = QueryTimeouts.READ_TIMEOUT_SECONDS)
    @RetryOnDatabaseFailover
    public ComponentDetails getComponent(String component, String system) {
        // Without a system, find the owner by name first and prepare that one system only, not the whole landscape
        ReportingSystemScore owner = system == null ? resolveOwner(component) : resolveSystem(system);
        List<ReportingComponentScore> scores = owner.getComponentScores();
        List<ReportingComponentScore> matches = scores.stream()
                .filter(score -> score.getComponentName().equalsIgnoreCase(component))
                .toList();
        // Names are unique, but only case-sensitively: the spelling as given wins over one differing in case
        ReportingComponentScore found = pickByName(component, matches, ReportingComponentScore::getComponentName,
                () -> new McpToolException(COMPONENT_NOT_FOUND, "No scored component with the name '%s'%s."
                        .formatted(component, system == null ? "" : " in the system '" + system + "'")));
        return ComponentDetails.of(owner.getSystemName(), found, clock.getZone(), source());
    }

    /** The scored system owning the component, found from the component names without any report data. */
    private ReportingSystemScore resolveOwner(String component) {
        LocalDate today = LocalDate.now(clock);
        List<Map.Entry<String, String>> matches = systemRepository.findAll().stream()
                .flatMap(system -> system.getSystemComponents().stream()
                        .filter(candidate -> candidate.getName().equalsIgnoreCase(component))
                        .map(candidate -> Map.entry(system.getName(), candidate.getName())))
                .toList();
        Map.Entry<String, String> owner = pickByName(component, matches, Map.Entry::getValue,
                () -> new McpToolException(COMPONENT_NOT_FOUND,
                        "No scored component with the name '%s'.".formatted(component)));
        return systemsPreparation.prepareSystemScores(owner.getKey(), trendPeriod.fromDay(today), today)
                .orElseThrow(() -> new McpToolException(COMPONENT_NOT_FOUND,
                        "No scored component with the name '%s'.".formatted(component)));
    }

    /**
     * The one match, preferring the spelling as given over one differing in case only.
     *
     * @throws McpToolException the given one for no match, an {@code INVALID_PARAMETER} for several
     */
    private static <T> T pickByName(String name, List<T> matches, Function<T, String> nameOf,
                                    Supplier<McpToolException> notFound) {
        List<T> exact = matches.stream().filter(match -> nameOf.apply(match).equals(name)).toList();
        List<T> candidates = exact.isEmpty() ? matches : exact;
        if (candidates.isEmpty()) {
            throw notFound.get();
        }
        if (candidates.size() > 1) {
            throw new McpToolException(INVALID_PARAMETER, "The name '%s' is ambiguous, it matches: %s. "
                    .formatted(name, candidates.stream().map(nameOf).sorted().collect(Collectors.joining(", ")))
                    + "Use the exact spelling.");
        }
        return candidates.getFirst();
    }

    @TransactionalReadReplica(timeoutString = QueryTimeouts.LANDSCAPE_READ_TIMEOUT_SECONDS)
    @RetryOnDatabaseFailover
    public ResultPage<RuleSummary> findRules(String query, boolean activeOnly, long offset, int limit) {
        long startedNanos = System.nanoTime();
        List<RuleDescription> knownRules = ruleRepository.getKnownRules();
        List<RuleDescription> matchingRules = knownRules.stream()
                .filter(description -> !activeOnly || description.active())
                .filter(description -> containsIgnoreCase(description.ruleId().id(), query)
                        || containsIgnoreCase(description.label(), query))
                .toList();
        List<String> activeIds = matchingRules.stream().filter(RuleDescription::active)
                .map(description -> description.ruleId().id()).toList();
        // Only a narrow search is prepared rule by rule; a broad one is cheaper as a single read of all
        Rules rules = readRules(activeIds.size() > NARROW_SEARCH_LIMIT ? null : activeIds, knownRules, startedNanos);
        List<RuleSummary> matching = matchingRules.stream()
                .map(description -> ruleSummary(rules, description))
                .toList();
        return ResultPage.of(matching, offset, limit, rules.source());
    }

    @TransactionalReadReplica(timeoutString = QueryTimeouts.READ_TIMEOUT_SECONDS)
    @RetryOnDatabaseFailover
    public RuleDetails getRule(String ruleId, long offset, int limit) {
        // The known rules come without any report data; resolve the ID before preparing a single rule. They are read
        // once, so the description, the shares and the prepared data all stem from the same configuration.
        List<RuleDescription> knownRules = ruleRepository.getKnownRules();
        RuleDescription description = resolveRule(ruleId, knownRules);
        RuleDetails details = ruleDetails(readRules(List.of(description.ruleId().id()), knownRules), description);
        // An inactive rule has no component lists, so paging only echoes the requested page
        return details.page(offset, limit);
    }

    @TransactionalReadReplica(timeoutString = QueryTimeouts.READ_TIMEOUT_SECONDS)
    @RetryOnDatabaseFailover
    public ViolationExplanation explainViolation(String component, String system, String rule) {
        ComponentDetails componentDetails = getComponent(component, system);
        List<RuleDescription> knownRules = ruleRepository.getKnownRules();
        RuleDescription description = resolveRule(rule, knownRules);
        RuleDetails ruleDetails = ruleDetails(readRules(List.of(description.ruleId().id()), knownRules), description);
        String ruleId = description.ruleId().id();

        Optional<RuleStateEntry> state = componentDetails.ruleStates().stream()
                .filter(entry -> entry.ruleId().equals(ruleId))
                .findFirst();
        LocalDate nonCompliantSince = ruleDetails.nonCompliantComponents().stream()
                .filter(entry -> isComponent(entry.system(), entry.component(), componentDetails))
                .map(RuleDetails.NonCompliantComponent::since)
                .findFirst().orElse(null);
        ViolationExplanation.GracePeriod gracePeriod = ruleDetails.gracePeriodComponents().stream()
                .filter(entry -> isComponent(entry.system(), entry.component(), componentDetails))
                .map(entry -> new ViolationExplanation.GracePeriod(ruleDetails.violationDelay(),
                        entry.violationDetectedAt(), entry.gracePeriodEndsAt()))
                .findFirst().orElse(null);
        List<Exemption> exemptions = ruleDetails.exemptions().stream()
                .filter(exemption -> componentDetails.name().equals(exemption.component()))
                .toList();
        String stateName = state.map(RuleStateEntry::state).orElse("NOT_EVALUATED");
        return new ViolationExplanation(componentDetails.system(), componentDetails.name(), ruleId, description.label(),
                description.active(), stateName,
                state.map(RuleStateEntry::comment).orElse(null),
                state.map(RuleStateEntry::details).orElse(List.of()),
                state.map(RuleStateEntry::lastStatusChange).orElse(null),
                nonCompliantSince, description.explanation(), description.weight(), ruleDetails.parameters(),
                exemptions, gracePeriod,
                guidance(stateName, description.active(), gracePeriod, exemptions,
                        pendingReevaluation(stateName, state, gracePeriod, ruleDetails)),
                ruleDetails.source());
    }

    private static boolean isComponent(String system, String component, ComponentDetails details) {
        return system.equals(details.system()) && component.equals(details.name());
    }

    /**
     * Whether the state is compliant but still carries the finding of an earlier violation although the grace period
     * has passed: the period ended after the last scoring run, which has not re-evaluated the component yet. The
     * stored state stays OK until then.
     */
    private static boolean pendingReevaluation(String stateName, Optional<RuleStateEntry> state,
                                               ViolationExplanation.GracePeriod gracePeriod, RuleDetails ruleDetails) {
        return stateName.equals("OK") && gracePeriod == null && ruleDetails.gracePeriodConfigured()
                && state.map(RuleStateEntry::comment).isPresent();
    }

    private static String guidance(String state, boolean ruleActive, ViolationExplanation.GracePeriod gracePeriod,
                                   List<Exemption> exemptions, boolean pendingReevaluation) {
        if (!ruleActive) {
            return "The rule is not active in this instance, so it is not evaluated for any component.";
        }
        if (gracePeriod != null && !state.equals("FAIL")) {
            return "A violation detected earlier is still within the grace period of the rule, which ends at "
                    + gracePeriod.gracePeriodEndsAt() + ". Fix it before the grace period ends, or the component "
                    + "counts as non-compliant.";
        }
        if (pendingReevaluation) {
            return "The stored state is still OK, but it carries the finding of an earlier violation and its grace "
                    + "period has ended. The component is re-evaluated by the next scoring run, after "
                    + "source.scoredAt, and will then fail unless the finding is fixed. Fix the finding named by "
                    + "'comment' and 'details' now; 'explanation' says how.";
        }
        return switch (state) {
            case "FAIL" -> "The component violates the rule. 'comment' and 'details' name what the evaluation found; "
                    + "'explanation' says what the rule checks and how to comply. Fix the findings in the component; "
                    + "the state is re-evaluated by the next scoring run, after source.scoredAt. If a finding cannot "
                    + "be fixed, an exemption of the rule has to be configured for the component.";
            case "OK" -> "The component complies with the rule. There is nothing to fix.";
            case "PAUSED" -> "The rule is temporarily exempted for this component; 'exemptions' tells why and until "
                    + "when. From the day it ends, the rule applies again and the component has to comply.";
            case "DISABLED" -> "The rule is permanently exempted for this component"
                    + (exemptions.isEmpty() ? "." : "; 'exemptions' tells why.") + " There is nothing to fix.";
            default -> "The rule has no state for this component: it has not been evaluated for it yet, for example "
                    + "because the component is new or no scoring run has completed since it appeared.";
        };
    }

    /**
     * The one rule with this ID, preferring the spelling as given over one differing in case only.
     *
     * @throws McpToolException {@code RULE_NOT_FOUND}, or {@code INVALID_PARAMETER} for several
     */
    private static RuleDescription resolveRule(String ruleId, List<RuleDescription> knownRules) {
        List<RuleDescription> matches = knownRules.stream()
                .filter(candidate -> candidate.ruleId().id().equalsIgnoreCase(ruleId))
                .toList();
        return pickByName(ruleId, matches, description -> description.ruleId().id(),
                () -> new McpToolException(RULE_NOT_FOUND, "No rule with the ID '%s'.".formatted(ruleId)));
    }

    private List<ReportingSystemScore> allSystems() {
        LocalDate today = LocalDate.now(clock);
        return systemsPreparation.prepareAllSystemsScores(trendPeriod.fromDay(today), today);
    }

    /**
     * Resolves the name from the system references, preferring the spelling as given over one differing in case,
     * then prepares that one system only.
     */
    private ReportingSystemScore resolveSystem(String system) {
        LocalDate today = LocalDate.now(clock);
        List<String> names = systemRepository.findAllSystemReferences().stream()
                .map(SystemReference::getName)
                .filter(name -> name.equalsIgnoreCase(system))
                .toList();
        McpToolException notFound = new McpToolException(SYSTEM_NOT_FOUND,
                "No scored system with the name '%s'.".formatted(system));
        String name = pickByName(system, names, Function.identity(), () -> notFound);
        return systemsPreparation.prepareSystemScores(name, trendPeriod.fromDay(today), today)
                .orElseThrow(() -> notFound);
    }

    private Rules readRules(List<String> ruleIds, List<RuleDescription> knownRules) {
        return readRules(ruleIds, knownRules, System.nanoTime());
    }

    /**
     * @param ruleIds      the only rules to prepare, or {@code null} to prepare all
     * @param startedNanos when the call started, so that waiting for the data of all rules stays within the
     *                     transaction timeout
     */
    private Rules readRules(List<String> ruleIds, List<RuleDescription> knownRules, long startedNanos) {
        LocalDate today = LocalDate.now(clock);
        List<ReportingRule> rules = ruleIds == null
                ? preparedRules.all(Duration.ofNanos(System.nanoTime() - startedNanos))
                : prepareRules(ruleIds, today);
        Map<String, ReportingRule> prepared = rules.stream()
                .filter(rule -> ruleIds == null || ruleIds.contains(rule.getRuleId()))
                .collect(Collectors.toMap(ReportingRule::getRuleId, rule -> rule));
        return new Rules(today, source(), knownRules, ruleRepository.getActiveRuleShares(), prepared);
    }

    /** The rules from the prepared data of all rules if it is ready, else prepared one by one. */
    private List<ReportingRule> prepareRules(List<String> ruleIds, LocalDate today) {
        if (ruleIds.isEmpty()) {
            return List.of();
        }
        return preparedRules.ifReady().orElseGet(() -> ruleIds.stream()
                .map(ruleId -> rulesPreparation.prepareRule(ruleId, trendPeriod.fromDay(today), today))
                .flatMap(Optional::stream)
                .toList());
    }

    private RuleSummary ruleSummary(Rules rules, RuleDescription description) {
        String ruleId = description.ruleId().id();
        if (!description.active()) {
            return new RuleSummary(ruleId, description.label(), false, null, null, null, null, null);
        }
        Optional<ReportingRule> prepared = Optional.ofNullable(rules.prepared().get(ruleId));
        int exemptionsInForce = (int) description.exemptions().stream()
                .filter(exemption -> effect(exemption.activationState(rules.today())) != ExemptionEffect.EXPIRED)
                .count();
        return new RuleSummary(ruleId, description.label(), true, description.weight(),
                rules.shares().get(description.ruleId()), latestConformanceRate(prepared),
                prepared.map(ReportingRule::getConformanceRateTrend).orElse(TrendIndicator.NO_DATA), exemptionsInForce);
    }

    private static Integer latestConformanceRate(Optional<ReportingRule> prepared) {
        return prepared.filter(rule -> !rule.getConformanceRates().isEmpty())
                .map(ReportingRule::getLatestConformanceRate).orElse(null);
    }

    private RuleDetails ruleDetails(Rules rules, RuleDescription description) {
        String ruleId = description.ruleId().id();
        Source source = rules.source();
        if (!description.active()) {
            return new RuleDetails(ruleId, description.label(), false, description.explanation(), null, null, null,
                    false, List.of(), List.of(), null, null, List.of(), List.of(), List.of(), 0, 0, 0, 0, null, source);
        }
        Optional<ReportingRule> prepared = Optional.ofNullable(rules.prepared().get(ruleId));
        boolean gracePeriodConfigured = description.violationDelay() != null && description.violationDelay().isPositive();
        return new RuleDetails(ruleId, description.label(), true, description.explanation(), description.weight(),
                rules.shares().get(description.ruleId()),
                description.violationDelay() == null ? null : description.violationDelay().toString(),
                gracePeriodConfigured,
                parameters(description.parameters()),
                exemptions(description.exemptions(), rules.today()),
                latestConformanceRate(prepared),
                prepared.map(ReportingRule::getConformanceRateTrend).orElse(TrendIndicator.NO_DATA),
                prepared.map(this::systemConformances).orElse(List.of()),
                prepared.map(this::nonCompliantComponents).orElse(List.of()),
                gracePeriodConfigured ? prepared.map(this::gracePeriodComponents).orElse(List.of()) : List.of(),
                0, 0, 0, 0, null, source);
    }

    private List<SystemConformance> systemConformances(ReportingRule rule) {
        return rule.getSystemConformanceRates().stream()
                .sorted(Comparator.comparing(ReportingRuleSystemConformanceRate::getSystemName))
                .map(rate -> new SystemConformance(rate.getSystemName(), rate.getLatestConformanceRate()))
                .toList();
    }

    private List<NonCompliantComponent> nonCompliantComponents(ReportingRule rule) {
        return rule.getNonCompliantComponents().stream()
                .sorted(Comparator.comparing(ReportingRuleNonCompliantComponent::getSystemName)
                        .thenComparing(ReportingRuleNonCompliantComponent::getComponentName))
                .map(component -> new NonCompliantComponent(component.getSystemName(), component.getComponentName(),
                        day(component.getNonComplianceSince())))
                .toList();
    }

    private List<GracePeriodComponent> gracePeriodComponents(ReportingRule rule) {
        // The prepared data is a snapshot of the last scoring run: a grace period may have ended since
        ZonedDateTime now = ZonedDateTime.now(clock);
        return rule.getGracePeriodComponents().stream()
                .filter(component -> component.getGracePeriodEndsAt().isAfter(now))
                .map(component -> {
                    RuleComment comment = RuleComment.of(component.getStateComment());
                    return new GracePeriodComponent(component.getSystemName(), component.getComponentName(),
                            comment.summary(), comment.details(), offset(component.getViolationDetectedAt()),
                            offset(component.getGracePeriodEndsAt()));
                })
                .toList();
    }

    private static List<Parameter> parameters(Map<String, String> parameters) {
        return parameters.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new Parameter(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static List<Exemption> exemptions(List<RuleComponentExemption> exemptions, LocalDate today) {
        Comparator<String> nullsLast = Comparator.nullsLast(Comparator.naturalOrder());
        return exemptions.stream()
                .sorted(Comparator.comparing(RuleComponentExemption::componentName, nullsLast)
                        .thenComparing(RuleComponentExemption::id, nullsLast))
                .map(exemption -> new Exemption(exemption.id(), exemption.componentName(), exemption.reason(),
                        exemption.until(), effect(exemption.activationState(today)), parameters(exemption.parameters())))
                .toList();
    }

    private static ExemptionEffect effect(RuleActivationState activationState) {
        return switch (activationState) {
            case EXEMPTED -> ExemptionEffect.DISABLED;
            case EXEMPTED_UNTIL -> ExemptionEffect.PAUSED;
            case ACTIVE -> ExemptionEffect.EXPIRED;
        };
    }

    private static boolean containsIgnoreCase(String value, String part) {
        return part == null || (value != null
                && value.toLowerCase(Locale.ROOT).contains(part.toLowerCase(Locale.ROOT)));
    }

    private OffsetDateTime offset(ZonedDateTime dateTime) {
        return dateTime == null ? null : dateTime.withZoneSameInstant(clock.getZone()).toOffsetDateTime();
    }

    private LocalDate day(ZonedDateTime dateTime) {
        return dateTime == null ? null : dateTime.withZoneSameInstant(clock.getZone()).toLocalDate();
    }

    private Source source() {
        return new Source(serverName, OffsetDateTime.now(clock), lastScoringRun.completedAt().orElse(null));
    }

    private record Rules(LocalDate today, Source source, List<RuleDescription> descriptions, Map<RuleId, BigDecimal> shares,
                         Map<String, ReportingRule> prepared) {
    }
}
