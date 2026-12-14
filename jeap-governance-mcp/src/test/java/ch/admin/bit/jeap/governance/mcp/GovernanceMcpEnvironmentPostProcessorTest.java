package ch.admin.bit.jeap.governance.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class GovernanceMcpEnvironmentPostProcessorTest {

    private final GovernanceMcpEnvironmentPostProcessor postProcessor = new GovernanceMcpEnvironmentPostProcessor();

    @Test
    void contributesTheServerDefaults() {
        MockEnvironment environment = new MockEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.ai.mcp.server.type")).isEqualTo("SYNC");
        assertThat(environment.getProperty("spring.ai.mcp.server.protocol")).isEqualTo("STATELESS");
        assertThat(environment.getProperty("spring.ai.mcp.server.stateless.mcp-endpoint")).isEqualTo("/mcp");
        assertThat(environment.getProperty("spring.ai.mcp.server.annotation-scanner.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("spring.ai.mcp.server.name")).isEqualTo("governance");
        assertThat(environment.getProperty("spring.ai.mcp.server.instructions"))
                .contains("find_systems", "get_system", "get_component", "find_rules", "get_rule", "explain_violation", "scoredAt");
        assertThat(environment.getProperty("spring.ai.mcp.server.capabilities.resource")).isEqualTo("false");
        assertThat(environment.getProperty("spring.ai.mcp.server.capabilities.prompt")).isEqualTo("false");
        assertThat(environment.getProperty("spring.ai.mcp.server.capabilities.completion")).isEqualTo("false");
    }

    @Test
    void opensTheToolsToEveryCaller_untilAnInstanceRequiresTheRole() {
        MockEnvironment open = new MockEnvironment();
        MockEnvironment protectedInstance = new MockEnvironment().withProperty("jeap.mcp.security.anonymous-access", "false");

        postProcessor.postProcessEnvironment(open, new SpringApplication());
        postProcessor.postProcessEnvironment(protectedInstance, new SpringApplication());

        assertThat(open.getProperty("jeap.mcp.security.anonymous-access", Boolean.class)).isTrue();
        assertThat(protectedInstance.getProperty("jeap.mcp.security.anonymous-access", Boolean.class)).isFalse();
    }

    @Test
    void protectsTheConnectionPoolAndCancelsSlowQueries() {
        MockEnvironment environment = new MockEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("jeap.mcp.limits.max-concurrent-calls", Integer.class)).isEqualTo(4);
        assertThat(environment.getProperty("jeap.mcp.tools.find_systems.max-concurrent-calls", Integer.class)).isEqualTo(2);
        assertThat(environment.getProperty("jeap.mcp.tools.find_rules.max-concurrent-calls", Integer.class)).isEqualTo(2);
        assertThat(environment.getProperty("jeap.mcp.tools.get_system.timeout")).isEqualTo("10s");
        assertThat(environment.getProperty("jeap.mcp.tools.get_rule.timeout")).isEqualTo("10s");
        assertThat(environment.getProperty("jeap.mcp.tools.explain_violation.timeout")).isEqualTo("12s");
        assertThat(environment.getProperty("jeap.governance.mcp.query-timeout-seconds", Integer.class))
                .as("below the shortest tool timeout of 10s").isEqualTo(9);
        assertThat(environment.getProperty("jeap.governance.mcp.landscape-query-timeout-seconds", Integer.class))
                .as("below the tool timeout of 15s of the queries across the landscape").isEqualTo(13);
    }

    @Test
    void theInstanceConfigurationWins() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("jeap.mcp.limits.max-concurrent-calls", "8");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        // Defaults sit behind an instance's own property sources
        assertThat(environment.getProperty("jeap.mcp.limits.max-concurrent-calls", Integer.class)).isEqualTo(8);
    }

    @Test
    void contributesTheDefaultsOnlyOnce() {
        MockEnvironment environment = new MockEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());
        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getPropertySources().stream()
                .filter(source -> source.getName().equals(GovernanceMcpEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)))
                .hasSize(1);
    }
}
