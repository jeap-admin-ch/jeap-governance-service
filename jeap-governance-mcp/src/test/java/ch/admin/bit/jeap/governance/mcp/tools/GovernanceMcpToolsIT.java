package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.domain.ComponentType;
import ch.admin.bit.jeap.governance.domain.System;
import ch.admin.bit.jeap.governance.domain.SystemComponent;
import ch.admin.bit.jeap.governance.domain.rule.RuleConformanceRate;
import ch.admin.bit.jeap.governance.domain.rule.RuleId;
import ch.admin.bit.jeap.governance.domain.rule.RuleState;
import ch.admin.bit.jeap.governance.domain.rule.State;
import ch.admin.bit.jeap.governance.domain.rule.SystemRuleConformanceRate;
import ch.admin.bit.jeap.governance.domain.scheduler.SchedulerRunRepository;
import ch.admin.bit.jeap.governance.domain.score.ComponentScore;
import ch.admin.bit.jeap.governance.domain.score.SystemScore;
import ch.admin.bit.jeap.governance.mcp.McpIntegrationTestBase;
import ch.admin.bit.jeap.mcp.config.McpProperties;
import ch.admin.bit.jeap.mcp.test.McpTestClient;
import ch.admin.bit.jeap.mcp.test.McpTestTokens;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.interceptor.TransactionAttributeSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * Tests what only the assembled application shows: the published tools and their schemas, reading real data from
 * PostgreSQL inside the tool call, the serialized results, the error contract on the wire and the protective defaults
 * reaching the starter and the query transactions. The security of the endpoint is covered by
 * {@code GovernanceMcpOpenAccessIT} and {@code GovernanceMcpProtectedAccessIT}, the tool logic by the unit tests.
 */
class GovernanceMcpToolsIT extends McpIntegrationTestBase {

    private static final int PORT = TestSocketUtils.findAvailableTcpPort();
    private static final LocalDate TODAY = LocalDate.now();
    private static final LocalDateTime SCORED_AT = LocalDateTime.of(2026, 10, 29, 10, 47, 12);
    private static final ZonedDateTime NOW = ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS);
    private static final ZonedDateTime VIOLATION_DETECTED_AT = NOW.minusDays(1);

    @Autowired
    private McpTestTokens tokens;
    @Autowired
    private McpProperties mcpProperties;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private SchedulerRunRepository schedulerRunRepository;
    @Autowired
    private TransactionAttributeSource transactionAttributeSource;

    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource
    static void server(DynamicPropertyRegistry registry) {
        serveOn(registry, PORT);
    }

    @BeforeEach
    void seed() {
        transactionTemplate.executeWithoutResult(_ -> {
            deleteAll();
            persistTestData();
        });
        schedulerRunRepository.saveLastRunDateTime("scoring", SCORED_AT);
    }

    @Test
    void listTools_publishesTheToolsAsReadOnly_withTheirParameters() {
        try (McpTestClient client = connect(tokens.withRoles(READ_ROLE))) {
            Map<String, McpSchema.Tool> tools = new HashMap<>();
            client.listTools().forEach(tool -> tools.put(tool.name(), tool));

            assertThat(tools).containsOnlyKeys("find_systems", "get_system", "get_component", "find_rules", "get_rule", "explain_violation");
            assertThat(schemaProperties(tools.get("find_systems")))
                    .containsOnlyKeys("query", "componentName", "offset", "limit");
            assertThat(requiredParameters(tools.get("find_systems"))).isEmpty();
            assertThat(schemaProperties(tools.get("get_system"))).containsOnlyKeys("system");
            assertThat(requiredParameters(tools.get("get_system"))).containsExactly("system");
            assertThat(schemaProperties(tools.get("get_component"))).containsOnlyKeys("component", "system");
            assertThat(requiredParameters(tools.get("get_component"))).containsExactly("component");
            assertThat(schemaProperties(tools.get("find_rules"))).containsOnlyKeys("query", "activeOnly", "offset", "limit");
            assertThat(requiredParameters(tools.get("find_rules"))).isEmpty();
            assertThat(schemaProperties(tools.get("get_rule"))).containsOnlyKeys("rule", "offset", "limit");
            assertThat(requiredParameters(tools.get("get_rule"))).containsExactly("rule");
            assertThat(schemaProperties(tools.get("explain_violation"))).containsOnlyKeys("component", "rule", "system");
            assertThat(requiredParameters(tools.get("explain_violation"))).containsExactlyInAnyOrder("component", "rule");
            tools.values().forEach(tool -> {
                assertThat(tool.annotations().readOnlyHint()).as(tool.name()).isTrue();
                assertThat(tool.annotations().destructiveHint()).as(tool.name()).isFalse();
                assertThat(tool.annotations().idempotentHint()).as(tool.name()).isTrue();
            });
        }
    }

    @Test
    void findSystems_listsTheScoredSystems_withSummaryAndSource() {
        JsonNode page = callSuccessfully("find_systems", Map.of());

        assertThat(page.get("total").asLong()).as("the system without a score is not listed").isEqualTo(1);
        assertThat(page.get("nextOffset").isNull()).isTrue();
        JsonNode jme = elements(page.get("items")).getFirst();
        assertThat(jme.get("name").asString()).isEqualTo("jme");
        assertThat(jme.get("score").asInt()).isEqualTo(65);
        assertThat(jme.get("trend").asString()).isEqualTo("DOWN");
        assertThat(jme.get("componentCount").asInt()).as("the gateway is ignored for governance").isEqualTo(2);
        assertSource(page.get("source"));
    }

    @Test
    void findSystems_filtersByNameAndComponent() {
        assertThat(callSuccessfully("find_systems", Map.of("query", "JM")).get("total").asLong()).isEqualTo(1);
        assertThat(callSuccessfully("find_systems", Map.of("query", "other")).get("total").asLong()).isZero();
        assertThat(callSuccessfully("find_systems", Map.of("componentName", "B-SERVICE")).get("total").asLong()).isEqualTo(1);
        assertThat(callSuccessfully("find_systems", Map.of("componentName", "edge-gateway")).get("total").asLong()).isZero();
        JsonNode beyondTheEnd = callSuccessfully("find_systems", Map.of("offset", 1));
        assertThat(elements(beyondTheEnd.get("items"))).isEmpty();
        assertThat(beyondTheEnd.get("nextOffset").isNull()).isTrue();
    }

    @Test
    void getSystem_returnsScoreHistoryAndComponents_ignoringTheCaseOfTheName() {
        JsonNode system = callSuccessfully("get_system", Map.of("system", "JME"));

        assertThat(system.get("name").asString()).isEqualTo("jme");
        assertThat(system.get("score").asInt()).isEqualTo(65);
        assertThat(system.get("trend").asString()).isEqualTo("DOWN");
        assertThat(elements(system.get("history"))).extracting(day -> day.get("score").asInt()).containsExactly(80, 70, 65);
        assertThat(elements(system.get("history")).getFirst().get("day").asString())
                .isEqualTo(TODAY.minusDays(2).toString());
        List<JsonNode> components = elements(system.get("components"));
        assertThat(components).extracting(component -> component.get("name").asString())
                .containsExactly("jme-a-service", "jme-b-service");
        assertThat(components.getFirst().get("score").asInt()).isEqualTo(90);
        assertThat(components.getFirst().get("failingRules").asInt()).isZero();
        assertThat(components.get(1).get("score").asInt()).isEqualTo(40);
        assertThat(components.get(1).get("failingRules").asInt()).isEqualTo(1);
        assertSource(system.get("source"));
    }

    @Test
    void getComponent_returnsTheRuleStatesWithTheirComments() {
        JsonNode component = callSuccessfully("get_component", Map.of("component", "JME-B-SERVICE", "system", "jme"));

        assertThat(component.get("system").asString()).isEqualTo("jme");
        assertThat(component.get("name").asString()).isEqualTo("jme-b-service");
        assertThat(component.get("score").asInt()).isEqualTo(40);
        assertThat(component.get("trend").asString()).isEqualTo("UNKNOWN");
        assertThat(elements(component.get("history"))).hasSize(1);
        List<JsonNode> ruleStates = elements(component.get("ruleStates"));
        assertThat(ruleStates).extracting(state -> state.get("ruleId").asString()).containsExactly(RULE_A, RULE_B);
        JsonNode failing = ruleStates.getFirst();
        assertThat(failing.get("name").asString()).isEqualTo("MCP Rule A");
        assertThat(failing.get("state").asString()).isEqualTo("FAIL");
        assertThat(failing.get("comment").asString()).isEqualTo("Unprotected endpoints:");
        assertThat(elements(failing.get("details"))).extracting(JsonNode::asString).containsExactly("'GET /a'", "'POST /b'");
        assertThat(OffsetDateTime.parse(failing.get("lastStatusChange").asString()).toInstant()).isEqualTo(NOW.toInstant());
        assertThat(ruleStates.get(1).get("state").asString()).isEqualTo("DISABLED");
        assertThat(ruleStates.get(1).get("comment").isNull()).isTrue();
        assertSource(component.get("source"));
    }

    @Test
    void getComponent_withoutTheSystem_findsItByName() {
        JsonNode component = callSuccessfully("get_component", Map.of("component", "jme-a-service"));

        assertThat(component.get("system").asString()).isEqualTo("jme");
        assertThat(component.get("score").asInt()).isEqualTo(90);
    }

    @Test
    void findRules_listsKnownRulesWithWeightShareAndConformance() {
        JsonNode page = callSuccessfully("find_rules", Map.of("query", "mcp"));

        List<JsonNode> rules = elements(page.get("items"));
        assertThat(rules).extracting(rule -> rule.get("ruleId").asString()).containsExactly(RULE_A, RULE_B);
        JsonNode a = rules.getFirst();
        assertThat(a.get("name").asString()).isEqualTo("MCP Rule A");
        assertThat(a.get("active").asBoolean()).isTrue();
        assertThat(a.get("weight").asInt()).isEqualTo(10);
        assertThat(a.get("conformanceRate").asInt()).isEqualTo(60);
        assertThat(a.get("trend").asString()).isEqualTo("DOWN");
        assertThat(a.get("exemptionCount").asInt()).as("the expired exemption is not counted").isEqualTo(1);
        assertThat(rules.get(1).get("conformanceRate").asInt()).isEqualTo(50);
        assertSource(page.get("source"));
    }

    @Test
    void findRules_canBeRestrictedToTheActiveRules() {
        List<JsonNode> all = elements(callSuccessfully("find_rules", Map.of()).get("items"));
        List<JsonNode> active = elements(callSuccessfully("find_rules", Map.of("activeOnly", true)).get("items"));

        assertThat(all).anyMatch(rule -> !rule.get("active").asBoolean());
        JsonNode inactive = all.stream().filter(rule -> !rule.get("active").asBoolean()).findFirst().orElseThrow();
        assertThat(inactive.get("weight").isNull()).isTrue();
        assertThat(inactive.get("conformanceRate").isNull()).isTrue();
        assertThat(inactive.get("exemptionCount").isNull()).isTrue();
        assertThat(active).isNotEmpty().allMatch(rule -> rule.get("active").asBoolean());
        assertThat(active).extracting(rule -> rule.get("ruleId").asString()).contains(RULE_A, RULE_B);
    }

    @Test
    void explainViolation_returnsTheFindingWithTheRule() {
        JsonNode explanation = callSuccessfully("explain_violation", Map.of("component", "jme-b-service", "rule", RULE_A));

        assertThat(explanation.get("system").asString()).isEqualTo("jme");
        assertThat(explanation.get("state").asString()).isEqualTo("FAIL");
        assertThat(explanation.get("guidance").asString()).isNotBlank();
        assertSource(explanation.get("source"));
        assertError("explain_violation", Map.of("component", "jme-b-service", "rule", "unknown"), "RULE_NOT_FOUND", "unknown");
    }

    @Test
    void getRule_returnsParametersExemptionsAndNonCompliantComponents() {
        JsonNode rule = callSuccessfully("get_rule", Map.of("rule", RULE_A.toUpperCase()));

        assertThat(rule.get("ruleId").asString()).isEqualTo(RULE_A);
        assertThat(rule.get("active").asBoolean()).isTrue();
        assertThat(rule.get("weight").asInt()).isEqualTo(10);
        assertThat(rule.get("conformanceRate").asInt()).isEqualTo(60);
        assertThat(elements(rule.get("systems"))).singleElement().satisfies(system -> {
            assertThat(system.get("system").asString()).isEqualTo("jme");
            assertThat(system.get("conformanceRate").asInt()).isEqualTo(70);
        });
        assertThat(elements(rule.get("exemptions"))).extracting(e -> e.get("id").asString() + ":" + e.get("effect").asString())
                .containsExactly("exemption-both:DISABLED", "exemption-expired:EXPIRED");
        assertThat(elements(rule.get("nonCompliantComponents"))).singleElement().satisfies(component -> {
            assertThat(component.get("system").asString()).isEqualTo("jme");
            assertThat(component.get("component").asString()).isEqualTo("jme-b-service");
            assertThat(component.get("since").asString())
                    .isEqualTo(NOW.withZoneSameInstant(ZoneId.systemDefault()).toLocalDate().toString());
        });
        assertThat(elements(rule.get("gracePeriodComponents"))).isEmpty();
        assertThat(rule.get("nonCompliantComponentsTotal").asInt()).isEqualTo(1);
        assertThat(rule.get("gracePeriodComponentsTotal").asInt()).isZero();
        assertThat(rule.get("nextOffset").isNull()).isTrue();
        assertSource(rule.get("source"));

        JsonNode ruleB = callSuccessfully("get_rule", Map.of("rule", RULE_B));
        assertThat(ruleB.get("violationDelay").asString()).isEqualTo("PT168H");
        assertThat(ruleB.get("gracePeriodConfigured").asBoolean()).isTrue();
        assertThat(elements(ruleB.get("gracePeriodComponents"))).singleElement().satisfies(component -> {
            assertThat(component.get("system").asString()).isEqualTo("jme");
            assertThat(component.get("component").asString()).isEqualTo("jme-a-service");
            assertThat(component.get("comment").asString()).isEqualTo("Outdated message contracts:");
            assertThat(elements(component.get("details"))).extracting(JsonNode::asString)
                    .containsExactly("FirstEvent uses 1.0.0, latest is 2.0.0", "SecondEvent uses 1.1.0, latest is 3.0.0");
            assertThat(OffsetDateTime.parse(component.get("violationDetectedAt").asString()).toInstant())
                    .isEqualTo(VIOLATION_DETECTED_AT.toInstant());
            assertThat(OffsetDateTime.parse(component.get("gracePeriodEndsAt").asString()).toInstant())
                    .isEqualTo(VIOLATION_DETECTED_AT.plusDays(7).toInstant());
        });
        assertThat(elements(ruleB.get("parameters"))).singleElement().satisfies(parameter -> {
            assertThat(parameter.get("name").asString()).isEqualTo("exempt-paths");
            assertThat(parameter.get("value").asString()).isEqualTo("/api/public");
        });
    }

    @Test
    void getRule_pagesTheComponentLists() {
        JsonNode firstPage = callSuccessfully("get_rule", Map.of("rule", RULE_A, "limit", 1, "offset", 0));
        assertThat(elements(firstPage.get("nonCompliantComponents"))).hasSize(1);
        assertThat(firstPage.get("nonCompliantComponentsTotal").asInt()).isEqualTo(1);
        assertThat(firstPage.get("nextOffset").isNull()).isTrue();

        JsonNode beyondTheEnd = callSuccessfully("get_rule", Map.of("rule", RULE_A, "offset", 5));
        assertThat(elements(beyondTheEnd.get("nonCompliantComponents"))).isEmpty();
        assertThat(beyondTheEnd.get("nonCompliantComponentsTotal").asInt()).isEqualTo(1);
        assertThat(beyondTheEnd.get("offset").asInt()).isEqualTo(5);
        assertError("get_rule", Map.of("rule", RULE_A, "limit", 0), "INVALID_PARAMETER", "limit");
    }

    @Test
    void getRule_ofAnInactiveRule_carriesNameOnly() {
        JsonNode rule = callSuccessfully("get_rule", Map.of("rule", "component-cdc-contractwithinsystem"));

        assertThat(rule.get("active").asBoolean()).isFalse();
        assertThat(rule.get("name").asString()).isEqualTo("Consumer Contract Within System");
        assertThat(rule.get("weight").isNull()).isTrue();
        assertThat(elements(rule.get("nonCompliantComponents"))).isEmpty();
    }

    @Test
    void errors_followTheStableContract() {
        assertError("get_system", Map.of("system", "unknown"), "SYSTEM_NOT_FOUND", "unknown");
        assertError("get_system", Map.of("system", "  "), "INVALID_PARAMETER", "system");
        assertError("get_component", Map.of("component", "unknown"), "COMPONENT_NOT_FOUND", "unknown");
        assertError("get_component", Map.of("component", "jme-a-service", "system", "other"),
                "SYSTEM_NOT_FOUND", "other");
        assertError("get_component", Map.of("component", "jme-d-service", "system", "jme"),
                "COMPONENT_NOT_FOUND", "jme-d-service");
        assertError("get_rule", Map.of("rule", "unknown"), "RULE_NOT_FOUND", "unknown");
        assertError("get_system", Map.of("system", "JME-UNKNOWN"), "SYSTEM_NOT_FOUND", "JME-UNKNOWN");
        assertError("find_systems", Map.of("limit", 0), "INVALID_PARAMETER", "limit");
        assertError("find_rules", Map.of("offset", -1), "INVALID_PARAMETER", "offset");
    }

    @Test
    void namesDifferingInCaseOnly_preferTheExactSpelling_andAreOtherwiseAmbiguous() {
        transactionTemplate.executeWithoutResult(_ -> {
            SystemComponent twin = SystemComponent.builder().name("JME-A-Service").type(ComponentType.BACKEND_SERVICE).build();
            System other = System.builder().name("JME").systemComponents(List.of(twin)).aliases(Set.of()).build();
            entityManager.persist(other);
            entityManager.persist(SystemScore.builder().system(other).score(50).day(TODAY).build());
            entityManager.persist(ComponentScore.builder().systemComponent(twin).score(50).day(TODAY).build());
        });

        assertThat(callSuccessfully("get_system", Map.of("system", "jme")).get("score").asInt()).isEqualTo(65);
        assertThat(callSuccessfully("get_system", Map.of("system", "JME")).get("score").asInt()).isEqualTo(50);
        assertError("get_system", Map.of("system", "Jme"), "INVALID_PARAMETER", "ambiguous");
        assertThat(callSuccessfully("get_component", Map.of("component", "jme-a-service")).get("score").asInt()).isEqualTo(90);
        assertThat(callSuccessfully("get_component", Map.of("component", "JME-A-Service")).get("score").asInt()).isEqualTo(50);
        assertError("get_component", Map.of("component", "Jme-A-Service"), "INVALID_PARAMETER", "ambiguous");
    }

    @Test
    void protectiveDefaults_reachTheStarterAndTheQueryTransactions() throws Exception {
        assertThat(mcpProperties.getLimits().getMaxConcurrentCalls()).isEqualTo(4);
        assertThat(mcpProperties.getTools().get("find_systems").getMaxConcurrentCalls()).isEqualTo(2);
        assertThat(mcpProperties.getTools().get("get_system").getTimeout()).isEqualTo(Duration.ofSeconds(10));

        for (String method : List.of("findSystems", "getSystem", "getComponent", "findRules", "getRule")) {
            Method query = java.util.Arrays.stream(GovernanceQueries.class.getMethods())
                    .filter(candidate -> candidate.getName().equals(method)).findFirst().orElseThrow();
            TransactionAttribute attribute = transactionAttributeSource.getTransactionAttribute(query, GovernanceQueries.class);
            assertThat(attribute).as(method).isNotNull();
            assertThat(attribute.isReadOnly()).as(method).isTrue();
            int expected = List.of("findSystems", "findRules").contains(method) ? 13 : 9;
            assertThat(attribute.getTimeout()).as(method + " statement timeout").isEqualTo(expected);
        }
    }

    private void assertSource(JsonNode source) {
        assertThat(source.get("name").asString()).isEqualTo("governance");
        assertThat(OffsetDateTime.parse(source.get("retrievedAt").asString()))
                .isCloseTo(OffsetDateTime.now(), within(Duration.ofMinutes(1)));
        assertThat(OffsetDateTime.parse(source.get("scoredAt").asString()).toInstant())
                .isEqualTo(SCORED_AT.atZone(ZoneId.systemDefault()).toInstant());
    }

    private JsonNode callSuccessfully(String tool, Map<String, Object> arguments) {
        McpTestClient.ToolResult result = call(tool, arguments);
        assertThat(result.isError()).as("%s failed: %s", tool, result.text()).isFalse();
        return json.readTree(result.text());
    }

    private void assertError(String tool, Map<String, Object> arguments, String code, String message) {
        McpTestClient.ToolResult result = call(tool, arguments);
        assertThat(result.isError()).as("%s %s", tool, arguments).isTrue();
        assertThat(result.errorCode()).as("%s %s", tool, arguments).isEqualTo(code);
        assertThat(result.text()).as("%s %s", tool, arguments).contains(message);
    }

    private McpTestClient.ToolResult call(String tool, Map<String, Object> arguments) {
        try (McpTestClient client = connect(tokens.withRoles(READ_ROLE))) {
            return client.call(tool, arguments);
        }
    }

    private static List<JsonNode> elements(JsonNode array) {
        List<JsonNode> elements = new ArrayList<>();
        array.forEach(elements::add);
        return elements;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> schemaProperties(McpSchema.Tool tool) {
        return (Map<String, Object>) tool.inputSchema().get("properties");
    }

    @SuppressWarnings("unchecked")
    private static List<String> requiredParameters(McpSchema.Tool tool) {
        Object required = tool.inputSchema().get("required");
        return required == null ? List.of() : (List<String>) required;
    }

    private void deleteAll() {
        for (String table : List.of("rule_state", "rule_conformance_rate", "system_rule_conformance_rate",
                "component_score", "system_score", "system_component", "system_aliases", "system")) {
            entityManager.createNativeQuery("DELETE FROM " + table).executeUpdate();
        }
    }

    private void persistTestData() {
        SystemComponent a = SystemComponent.builder().name("jme-a-service").type(ComponentType.BACKEND_SERVICE).build();
        SystemComponent b = SystemComponent.builder().name("jme-b-service").type(ComponentType.SELF_CONTAINED_SYSTEM).build();
        SystemComponent gateway = SystemComponent.builder().name("jme-edge-gateway").type(ComponentType.GATEWAY).build();
        System jme = System.builder().name("jme").systemComponents(List.of(a, b, gateway)).aliases(Set.of()).build();
        entityManager.persist(jme);
        SystemComponent otherComponent = SystemComponent.builder().name("jme-d-service").type(ComponentType.BACKEND_SERVICE).build();
        entityManager.persist(System.builder().name("other").systemComponents(List.of(otherComponent)).aliases(Set.of()).build());

        entityManager.persist(SystemScore.builder().system(jme).score(80).day(TODAY.minusDays(2)).build());
        entityManager.persist(SystemScore.builder().system(jme).score(70).day(TODAY.minusDays(1)).build());
        entityManager.persist(SystemScore.builder().system(jme).score(65).day(TODAY).build());
        for (int daysAgo = 2; daysAgo >= 0; daysAgo--) {
            entityManager.persist(ComponentScore.builder().systemComponent(a).score(90).day(TODAY.minusDays(daysAgo)).build());
            entityManager.persist(ComponentScore.builder().systemComponent(gateway).score(10).day(TODAY.minusDays(daysAgo)).build());
        }
        entityManager.persist(ComponentScore.builder().systemComponent(b).score(40).day(TODAY).build());

        entityManager.persist(RuleConformanceRate.builder().ruleId(RULE_A).conformanceRate(80).day(TODAY.minusDays(1)).build());
        entityManager.persist(RuleConformanceRate.builder().ruleId(RULE_A).conformanceRate(60).day(TODAY).build());
        entityManager.persist(RuleConformanceRate.builder().ruleId(RULE_B).conformanceRate(50).day(TODAY).build());
        entityManager.persist(SystemRuleConformanceRate.builder().systemId(jme.getId()).ruleId(RULE_A).conformanceRate(70).day(TODAY).build());

        persistRuleState(a, RULE_A, State.OK, null, null);
        // Compliant again, but still within the grace period of rule B
        persistRuleState(a, RULE_B, State.OK, "Outdated message contracts:\nFirstEvent uses 1.0.0, latest is 2.0.0\n\nSecondEvent uses 1.1.0, latest is 3.0.0", VIOLATION_DETECTED_AT);
        persistRuleState(b, RULE_A, State.FAIL, "Unprotected endpoints:\n'GET /a'\n'POST /b'", null);
        persistRuleState(b, RULE_B, State.DISABLED, null, null);
        persistRuleState(gateway, RULE_A, State.FAIL, "Ignored for governance", null);
        entityManager.flush();
    }

    private void persistRuleState(SystemComponent component, String ruleId, State state, String comment,
                                  ZonedDateTime violationDetectedAt) {
        RuleState ruleState = RuleState.builder().systemComponent(component).ruleId(RuleId.of(ruleId)).state(state)
                .ruleStateComment(comment).build();
        setField(ruleState, "modifiedAt", NOW);
        setField(ruleState, "violationDetectedAt", violationDetectedAt);
        entityManager.persist(ruleState);
    }
}
