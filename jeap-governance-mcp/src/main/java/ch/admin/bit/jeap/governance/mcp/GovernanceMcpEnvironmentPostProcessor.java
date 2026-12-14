package ch.admin.bit.jeap.governance.mcp;

import ch.admin.bit.jeap.governance.mcp.tools.GovernanceMcpRuleTools;
import ch.admin.bit.jeap.governance.mcp.tools.GovernanceMcpSystemTools;
import ch.admin.bit.jeap.governance.mcp.tools.QueryTimeouts;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Contributes the MCP server defaults of the governance service with the lowest precedence, so an instance can still
 * override each of them. This is done as an environment post processor rather than a {@code @PropertySource} because
 * Spring AI selects its transport auto-configuration by a condition on {@code spring.ai.mcp.server.protocol}, which is
 * evaluated before a {@code @PropertySource} would be loaded.
 */
public class GovernanceMcpEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "governanceMcpDefaults";

    static final String SERVER_NAME = "governance";

    private static final String INSTRUCTIONS = """
            Governance service: how well the systems and components of the application landscape comply with the \
            governance rules. Every component is evaluated against a set of weighted rules; the component score is \
            the weighted share of rules it complies with in percent, and the score of a system the average of its \
            components. Use find_systems to list or search the scored systems with their score and trend, \
            get_system for one system with the scores of its components, and get_component for the score history \
            and the state of every rule of one component, including why a rule fails. Use find_rules for the rules \
            with their weight and conformance rate, and get_rule for one rule with its explanation, parameters, \
            exemptions and the components that do not comply. To find out why one component fails a rule and how to fix \
            it, use explain_violation: it returns the finding, the rule's explanation, the exemptions and the grace \
            period in one call. Trends (UP, DOWN, STABLE, UNKNOWN, NO_DATA) \
            are calculated over the trend period. source.scoredAt tells when the last scoring run completed.""";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults()));
        }
    }

    static Map<String, Object> defaults() {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.ai.mcp.server.name", SERVER_NAME);
        String version = GovernanceMcpEnvironmentPostProcessor.class.getPackage().getImplementationVersion();
        if (version != null) {
            defaults.put("spring.ai.mcp.server.version", version);
        }
        defaults.put("spring.ai.mcp.server.instructions", INSTRUCTIONS);
        // The jEAP MCP starter only supports a SYNC, STATELESS server
        defaults.put("spring.ai.mcp.server.type", "SYNC");
        defaults.put("spring.ai.mcp.server.protocol", "STATELESS");
        defaults.put("spring.ai.mcp.server.stateless.mcp-endpoint", "/mcp");
        defaults.put("spring.ai.mcp.server.annotation-scanner.enabled", "true");
        // Open for now, like the Architecture Repository: requests without a token reach the endpoint, and every tool
        // permits every caller (McpAccess). Set to false to require the role of the docs API for all tools.
        defaults.put("jeap.mcp.security.anonymous-access", "true");
        // Only tools are offered
        defaults.put("spring.ai.mcp.server.capabilities.resource", "false");
        defaults.put("spring.ai.mcp.server.capabilities.prompt", "false");
        defaults.put("spring.ai.mcp.server.capabilities.completion", "false");
        // find_systems and find_rules prepare the report data of the whole landscape
        defaults.put("jeap.mcp.tools." + GovernanceMcpSystemTools.FIND_SYSTEMS + ".timeout", "15s");
        defaults.put("jeap.mcp.tools." + GovernanceMcpSystemTools.GET_SYSTEM + ".timeout", "10s");
        defaults.put("jeap.mcp.tools." + GovernanceMcpSystemTools.GET_COMPONENT + ".timeout", "10s");
        defaults.put("jeap.mcp.tools." + GovernanceMcpRuleTools.FIND_RULES + ".timeout", "15s");
        defaults.put("jeap.mcp.tools." + GovernanceMcpRuleTools.GET_RULE + ".timeout", "10s");
        defaults.put("jeap.mcp.tools." + GovernanceMcpRuleTools.EXPLAIN_VIOLATION + ".timeout", "12s");
        // Each tool call holds a database connection; stay well below the connection pool (10 by default) shared
        // with the REST API, the data import and the scoring.
        defaults.put("jeap.mcp.limits.max-concurrent-calls", "4");
        defaults.put("jeap.mcp.tools." + GovernanceMcpSystemTools.FIND_SYSTEMS + ".max-concurrent-calls", "2");
        defaults.put("jeap.mcp.tools." + GovernanceMcpRuleTools.FIND_RULES + ".max-concurrent-calls", "2");
        // Below the tool timeouts, so the database cancels a slow query before the starter gives up on the call
        defaults.put(QueryTimeouts.PROPERTY, QueryTimeouts.DEFAULT_SECONDS);
        defaults.put(QueryTimeouts.LANDSCAPE_PROPERTY, QueryTimeouts.LANDSCAPE_DEFAULT_SECONDS);
        return defaults;
    }
}
