package ch.admin.bit.jeap.governance.mcp;

import ch.admin.bit.jeap.governance.domain.SystemComponent;
import ch.admin.bit.jeap.governance.domain.plugin.rule.Rule;
import ch.admin.bit.jeap.governance.domain.plugin.rule.RuleMetadata;
import ch.admin.bit.jeap.governance.domain.plugin.rule.RuleParameters;
import ch.admin.bit.jeap.governance.domain.plugin.rule.RuleResult;
import ch.admin.bit.jeap.governance.domain.rule.RuleId;
import ch.admin.bit.jeap.governance.web.GovernanceApplication;
import ch.admin.bit.jeap.mcp.test.McpTestClient;
import ch.admin.bit.jeap.mcp.test.McpTestSupportConfiguration;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Runs the assembled governance service with this module over real HTTP, the way an AI client uses it: with the MCP
 * client and the signed tokens of {@code jeap-spring-boot-mcp-starter-test}, against a real PostgreSQL, under the
 * context path of {@code application.yml}.
 * <p>
 * The port is fixed before the context starts because the resource server resolves its JWK set URI - the test JWKS
 * endpoint of the application itself - at startup. The container is started once per test JVM and never stopped,
 * because cached contexts outlive any per-class lifecycle.
 */
@SpringBootTest(classes = GovernanceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@Import({McpTestSupportConfiguration.class, McpIntegrationTestBase.TestRules.class})
public abstract class McpIntegrationTestBase {

    protected static final String CONTEXT_PATH = "/jeap-governance-service";
    protected static final String MCP_ENDPOINT = CONTEXT_PATH + "/mcp";
    protected static final String READ_ROLE = "testsystem_@governance-documentation_#read";
    protected static final String RULE_A = "mcp-rule-a";
    protected static final String RULE_B = "mcp-rule-b";

    private static final String TOOLS_LIST = """
            {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}""";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:17-alpine").asCompatibleSubstituteFor("postgres:17-alpine"));

    static {
        POSTGRES.start();
    }

    private final HttpClient http = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /**
     * To be called from a {@code @DynamicPropertySource} method of each test class, with a port of its own.
     */
    protected static void serveOn(DynamicPropertyRegistry registry, int port) {
        registry.add("server.port", () -> port);
        registry.add("jeap.security.oauth2.resourceserver.authorization-server.jwk-set-uri",
                () -> "http://localhost:" + port + CONTEXT_PATH + "/mcp-test-jwks/jwks.json");
    }

    protected String serverUrl() {
        return "http://localhost:" + port;
    }

    protected McpTestClient connect(String bearerToken) {
        return McpTestClient.connect(serverUrl(), MCP_ENDPOINT, bearerToken);
    }

    /** An MCP client sending no token at all, which {@link McpTestClient} cannot do. Close it after use. */
    protected McpSyncClient connectAnonymously() {
        var transport = HttpClientStreamableHttpTransport.builder(serverUrl()).endpoint(MCP_ENDPOINT).build();
        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(20))
                .initializationTimeout(Duration.ofSeconds(20))
                .build();
        client.initialize();
        return client;
    }

    /** A raw JSON-RPC {@code tools/list}, for the requests a well-behaved client never sends. */
    protected HttpResponse<String> postMcp(String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(serverUrl() + MCP_ENDPOINT))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(TOOLS_LIST));
        return send(request, authorization);
    }

    protected HttpResponse<String> get(String path, String authorization) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(serverUrl() + CONTEXT_PATH + path)).GET(), authorization);
    }

    private HttpResponse<String> send(HttpRequest.Builder request, String authorization) throws Exception {
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** The two rules of an instance's own that {@code application.yml} activates. */
    static class TestRules {

        @Bean
        Rule mcpRuleA() {
            return new TestRule(RULE_A, "MCP Rule A");
        }

        @Bean
        Rule mcpRuleB() {
            return new TestRule(RULE_B, "MCP Rule B");
        }
    }

    private record TestRule(String ruleId, String label) implements Rule {
        @Override
        public RuleMetadata metadata() {
            return new RuleMetadata(RuleId.of(ruleId), label);
        }

        @Override
        public RuleResult evaluate(SystemComponent systemComponent, RuleParameters ruleParameters) {
            return RuleResult.ok();
        }
    }
}
