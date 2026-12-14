package ch.admin.bit.jeap.governance.mcp;

import ch.admin.bit.jeap.governance.mcp.tools.GovernanceMcpRuleTools;
import ch.admin.bit.jeap.governance.mcp.tools.GovernanceMcpSystemTools;
import ch.admin.bit.jeap.mcp.config.McpProperties;
import ch.admin.bit.jeap.mcp.test.McpTestClient;
import ch.admin.bit.jeap.mcp.test.McpTestTokens;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The MCP endpoint as the module configures it by default: open to every caller
 * ({@code jeap.mcp.security.anonymous-access=true}). The tools need neither a token nor the role - but a token that is
 * present is still validated, and opening the MCP endpoint opens nothing else.
 */
class GovernanceMcpOpenAccessIT extends McpIntegrationTestBase {

    private static final int PORT = TestSocketUtils.findAvailableTcpPort();

    @Autowired
    private McpTestTokens tokens;
    @Autowired
    private McpProperties mcpProperties;

    @DynamicPropertySource
    static void server(DynamicPropertyRegistry registry) {
        serveOn(registry, PORT);
    }

    @Test
    void isTheDefaultOfTheModule() {
        assertThat(mcpProperties.getSecurity().isAnonymousAccess()).isTrue();
    }

    @Test
    void aCallerWithoutAToken_canListAndCallEveryTool() {
        McpSyncClient client = connectAnonymously();
        try {
            assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name).containsExactlyInAnyOrder(
                    GovernanceMcpSystemTools.FIND_SYSTEMS, GovernanceMcpSystemTools.GET_SYSTEM,
                    GovernanceMcpSystemTools.GET_COMPONENT, GovernanceMcpRuleTools.FIND_RULES,
                    GovernanceMcpRuleTools.GET_RULE, GovernanceMcpRuleTools.EXPLAIN_VIOLATION);

            assertThat(call(client, GovernanceMcpSystemTools.FIND_SYSTEMS, Map.of()).isError()).isFalse();
            assertThat(call(client, GovernanceMcpRuleTools.FIND_RULES, Map.of()).isError()).isFalse();
            // Reaching the tool is what counts here: an unknown name is a business error, not FORBIDDEN
            assertThat(call(client, GovernanceMcpSystemTools.GET_SYSTEM, Map.of("system", "unknown")).errorCode())
                    .isEqualTo("SYSTEM_NOT_FOUND");
            assertThat(call(client, GovernanceMcpSystemTools.GET_COMPONENT, Map.of("component", "unknown")).errorCode())
                    .isEqualTo("COMPONENT_NOT_FOUND");
            assertThat(call(client, GovernanceMcpRuleTools.GET_RULE, Map.of("rule", "unknown")).errorCode())
                    .isEqualTo("RULE_NOT_FOUND");
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    void aCallerWithAValidTokenWithoutTheRole_canCallTheTools() {
        try (McpTestClient client = connect(tokens.withRoles())) {
            assertThat(client.call(GovernanceMcpSystemTools.FIND_SYSTEMS).isError()).isFalse();
        }
    }

    @Test
    void aTokenThatIsPresent_isStillValidated() throws Exception {
        assertThat(postMcp(null).statusCode()).as("no token").isEqualTo(200);
        assertThat(postMcp("Bearer " + tokens.expired(READ_ROLE)).statusCode()).as("expired token").isEqualTo(401);
        assertThat(postMcp("Bearer " + tokens.fromUnknownIssuer(READ_ROLE)).statusCode()).as("unknown issuer").isEqualTo(401);
    }

    @Test
    void openingTheMcpEndpoint_opensNothingElse() throws Exception {
        assertThat(get("/docs-api/systems", null).statusCode()).as("docs API").isEqualTo(401);
        assertThat(get("/docs-api/systems", "Bearer " + tokens.withRoles()).statusCode()).as("docs API role").isEqualTo(403);
        assertThat(get("/api/not-mapped", null).statusCode()).as("management API").isEqualTo(401);
    }

    private static McpTestClient.ToolResult call(McpSyncClient client, String tool, Map<String, Object> arguments) {
        return new McpTestClient.ToolResult(client.callTool(new McpSchema.CallToolRequest(tool, arguments)));
    }
}
