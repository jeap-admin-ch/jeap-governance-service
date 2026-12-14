package ch.admin.bit.jeap.governance.mcp;

import ch.admin.bit.jeap.governance.mcp.tools.GovernanceMcpRuleTools;
import ch.admin.bit.jeap.governance.mcp.tools.GovernanceMcpSystemTools;
import ch.admin.bit.jeap.mcp.test.McpTestClient;
import ch.admin.bit.jeap.mcp.test.McpTestTokens;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.TestSocketUtils;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The MCP endpoint with authentication switched on ({@code jeap.mcp.security.anonymous-access=false}): authenticated,
 * and every tool requires the role of the docs API, on the running application under a context path.
 */
@TestPropertySource(properties = "jeap.mcp.security.anonymous-access=false")
class GovernanceMcpProtectedAccessIT extends McpIntegrationTestBase {

    private static final int PORT = TestSocketUtils.findAvailableTcpPort();
    private static final Map<String, Map<String, Object>> CALLS = Map.of(
            GovernanceMcpSystemTools.FIND_SYSTEMS, Map.of(),
            GovernanceMcpSystemTools.GET_SYSTEM, Map.of("system", "any"),
            GovernanceMcpSystemTools.GET_COMPONENT, Map.of("component", "any"),
            GovernanceMcpRuleTools.FIND_RULES, Map.of(),
            GovernanceMcpRuleTools.GET_RULE, Map.of("rule", "any"),
            GovernanceMcpRuleTools.EXPLAIN_VIOLATION, Map.of("component", "any", "rule", "any"));

    @Autowired
    private McpTestTokens tokens;

    @DynamicPropertySource
    static void server(DynamicPropertyRegistry registry) {
        serveOn(registry, PORT);
    }

    @Test
    void mcpWithoutToken_isUnauthorized_withAChallengePointingToTheMetadataUnderTheContextPath() throws Exception {
        HttpResponse<String> response = postMcp(null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(challenge -> assertThat(challenge)
                .startsWith("Bearer")
                .contains("resource_metadata=\"" + serverUrl() + CONTEXT_PATH + "/.well-known/oauth-protected-resource\""));
    }

    @Test
    void mcpWithAnInvalidToken_isUnauthorized() throws Exception {
        assertThat(postMcp("Bearer " + tokens.expired(READ_ROLE)).statusCode()).as("expired").isEqualTo(401);
        assertThat(postMcp("Bearer " + tokens.fromUnknownIssuer(READ_ROLE)).statusCode()).as("unknown issuer").isEqualTo(401);
        assertThat(postMcp("Bearer " + tokens.signedByUnknownKey(READ_ROLE)).statusCode()).as("unknown key").isEqualTo(401);
    }

    @Test
    void readerCanListAndCallEveryTool() {
        try (McpTestClient client = connect(tokens.withRoles(READ_ROLE))) {
            assertThat(client.listTools()).extracting(McpSchema.Tool::name)
                    .containsExactlyInAnyOrder(CALLS.keySet().toArray(String[]::new));
            // Reaching the tool is what counts: an unknown name is a business error, not FORBIDDEN
            assertThat(client.call(GovernanceMcpSystemTools.GET_SYSTEM, Map.of("system", "unknown")).errorCode())
                    .isEqualTo("SYSTEM_NOT_FOUND");
            assertThat(client.call(GovernanceMcpRuleTools.GET_RULE, Map.of("rule", "unknown")).errorCode())
                    .isEqualTo("RULE_NOT_FOUND");
        }
    }

    @ParameterizedTest(name = "roles [{0}] cannot call a tool")
    @ValueSource(strings = {"", "testsystem_@governance-documentation_#write", "othersystem_@governance-documentation_#read",
            "testsystem_@governance_#admin"})
    void callerWithoutTheReadRole_isAuthenticatedButForbiddenFromEveryTool(String role) {
        String token = role.isEmpty() ? tokens.withRoles() : tokens.withRoles(role);
        try (McpTestClient client = connect(token)) {
            CALLS.forEach((tool, arguments) -> {
                McpTestClient.ToolResult result = client.call(tool, arguments);
                assertThat(result.isError()).as(tool).isTrue();
                assertThat(result.errorCode()).as(tool).isEqualTo("FORBIDDEN");
            });
        }
    }

    @Test
    void docsApiChain_isUnchanged_andAcceptsTheSameRole() throws Exception {
        assertThat(get("/docs-api/systems", null).statusCode()).isEqualTo(401);
        assertThat(get("/docs-api/systems", "Bearer " + tokens.withRoles()).statusCode()).isEqualTo(403);
        assertThat(get("/docs-api/systems", "Bearer " + tokens.withRoles(READ_ROLE)).statusCode()).isEqualTo(200);
    }
}
