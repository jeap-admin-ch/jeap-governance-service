package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.TrendIndicator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * A rule as returned by {@code get_rule}. An inactive rule carries its name and explanation only.
 *
 * @param explanation            the rule's explanation, Markdown shipped with the rule; {@code null} if it has none
 * @param violationDelay         the violation grace period as ISO 8601 duration
 * @param gracePeriodConfigured  whether the rule has a violation grace period
 * @param parameters             the configured rule parameters, sorted by name
 * @param exemptions             the component exemptions naming the rule, sorted by component and ID
 * @param conformanceRate        latest conformance rate in percent, {@code null} without one
 * @param systems                the latest conformance rate per system, sorted by system
 * @param nonCompliantComponents sorted by system and component
 * @param gracePeriodComponents  the components whose violation is still within the grace period
 * @param nonCompliantComponentsTotal number of all non-compliant components, over all pages
 * @param gracePeriodComponentsTotal  number of all components within the grace period, over all pages
 * @param offset                 number of entries skipped in each of the two component lists
 * @param limit                  maximum number of entries in each of the two component lists
 * @param nextOffset             offset of the next page of the component lists, or {@code null} if both end here
 */
public record RuleDetails(String ruleId,
                          String name,
                          boolean active,
                          String explanation,
                          Integer weight,
                          BigDecimal share,
                          String violationDelay,
                          boolean gracePeriodConfigured,
                          List<Parameter> parameters,
                          List<Exemption> exemptions,
                          Integer conformanceRate,
                          TrendIndicator trend,
                          List<SystemConformance> systems,
                          List<NonCompliantComponent> nonCompliantComponents,
                          List<GracePeriodComponent> gracePeriodComponents,
                          int nonCompliantComponentsTotal,
                          int gracePeriodComponentsTotal,
                          long offset,
                          int limit,
                          Long nextOffset,
                          Source source) {

    /** The given page of both component lists; everything else is unchanged. */
    RuleDetails page(long firstEntry, int maxEntries) {
        int nonCompliantTotal = nonCompliantComponents.size();
        int gracePeriodTotal = gracePeriodComponents.size();
        long end = firstEntry + maxEntries;
        Long next = end < Math.max(nonCompliantTotal, gracePeriodTotal) ? Long.valueOf(end) : null;
        return new RuleDetails(ruleId, name, active, explanation, weight, share, violationDelay,
                gracePeriodConfigured, parameters, exemptions, conformanceRate, trend, systems,
                nonCompliantComponents.stream().skip(firstEntry).limit(maxEntries).toList(),
                gracePeriodComponents.stream().skip(firstEntry).limit(maxEntries).toList(),
                nonCompliantTotal, gracePeriodTotal, firstEntry, maxEntries, next, source);
    }

    public record Parameter(String name, String value) {
    }

    /**
     * @param effect PAUSED: until a day not yet passed, DISABLED: without an end day, EXPIRED: the end day has
     *               passed and the rule applies again
     * @param until  the day a temporary exemption ends, from which the rule applies again; {@code null} if permanent
     */
    public record Exemption(String id, String component, String reason, LocalDate until, ExemptionEffect effect,
                            List<Parameter> parameters) {
    }

    public enum ExemptionEffect {
        PAUSED, DISABLED, EXPIRED
    }

    public record SystemConformance(String system, int conformanceRate) {
    }

    /** @param since the day since which the component has been non-compliant */
    public record NonCompliantComponent(String system, String component, LocalDate since) {
    }

    public record GracePeriodComponent(String system, String component, String comment, List<String> details,
                                       OffsetDateTime violationDetectedAt, OffsetDateTime gracePeriodEndsAt) {
    }
}
