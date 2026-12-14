package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.mcp.McpToolException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GovernanceMcpToolsTest {

    private final GovernanceQueries queries = mock(GovernanceQueries.class);
    private final GovernanceMcpSystemTools systemTools = new GovernanceMcpSystemTools(queries);
    private final GovernanceMcpRuleTools ruleTools = new GovernanceMcpRuleTools(queries);

    @Test
    void findSystems_passesTheTrimmedFilters_andTheDefaultPage() {
        systemTools.findSystems(" jme ", "", null, null);

        verify(queries).findSystems("jme", null, 0, GovernanceMcpSystemTools.FIND_SYSTEMS_DEFAULT_LIMIT);
    }

    @Test
    void findSystems_validatesThePageBeforeReadingAnything() {
        assertInvalid(() -> systemTools.findSystems(null, null, -1, null));
        assertInvalid(() -> systemTools.findSystems(null, null, null, 0));
        assertInvalid(() -> systemTools.findSystems(null, null, null, GovernanceMcpSystemTools.FIND_SYSTEMS_MAX_LIMIT + 1));
        verifyNoInteractions(queries);
    }

    @Test
    void getSystem_requiresTheSystem() {
        assertInvalid(() -> systemTools.getSystem("  "));
        assertInvalid(() -> systemTools.getSystem(null));
        verifyNoInteractions(queries);
    }

    @Test
    void getComponent_requiresTheComponent_andTreatsABlankSystemAsAbsent() {
        assertInvalid(() -> systemTools.getComponent(null, "jme"));

        systemTools.getComponent(" jme-a-service ", " ");

        verify(queries).getComponent("jme-a-service", null);
    }

    @Test
    void parameters_rejectControlCharactersAndOverlongValues() {
        assertInvalid(() -> systemTools.getSystem("jme\nother"));
        assertInvalid(() -> systemTools.getSystem("x".repeat(ToolParameters.MAX_LENGTH + 1)));
        verifyNoInteractions(queries);
    }

    @Test
    void findRules_passesTheFilters_andTheDefaultPage() {
        ruleTools.findRules(" naming ", true, null, null);
        ruleTools.findRules(null, null, 5, 10);

        verify(queries).findRules("naming", true, 0, GovernanceMcpRuleTools.FIND_RULES_DEFAULT_LIMIT);
        verify(queries).findRules(null, false, 5, 10);
    }

    @Test
    void findRules_validatesThePage() {
        assertInvalid(() -> ruleTools.findRules(null, null, -1, null));
        assertInvalid(() -> ruleTools.findRules(null, null, null, GovernanceMcpRuleTools.FIND_RULES_MAX_LIMIT + 1));
        verifyNoInteractions(queries);
    }

    @Test
    void getRule_validatesThePage() {
        assertInvalid(() -> ruleTools.getRule("rule", -1, null));
        assertInvalid(() -> ruleTools.getRule("rule", null, 0));
        assertInvalid(() -> ruleTools.getRule("rule", null, GovernanceMcpRuleTools.GET_RULE_MAX_LIMIT + 1));
        verifyNoInteractions(queries);
    }

    @Test
    void getRule_requiresTheRule() {
        assertInvalid(() -> ruleTools.getRule(" ", null, null));

        ruleTools.getRule(" component-naming-convention ", null, null);
        ruleTools.getRule("rule", 3, 7);

        verify(queries).getRule("component-naming-convention", 0, GovernanceMcpRuleTools.GET_RULE_DEFAULT_LIMIT);
        verify(queries).getRule("rule", 3, 7);
    }

    @Test
    void explainViolation_requiresComponentAndRule() {
        assertInvalid(() -> ruleTools.explainViolation(" ", "rule", null));
        assertInvalid(() -> ruleTools.explainViolation("component", null, null));

        ruleTools.explainViolation(" component ", " rule ", " system ");
        ruleTools.explainViolation("component", "rule", null);

        verify(queries).explainViolation("component", "system", "rule");
        verify(queries).explainViolation("component", null, "rule");
    }

    @Test
    void aQueryCancelledAtItsTimeout_isReportedAsTimeout() {
        when(queries.getSystem(anyString())).thenThrow(new QueryTimeoutException("cancelled"));
        when(queries.getRule(anyString(), anyLong(), anyInt())).thenThrow(new TransactionTimedOutException("timed out"));

        assertError(() -> systemTools.getSystem("jme"), "TIMEOUT");
        assertError(() -> ruleTools.getRule("some-rule", null, null), "TIMEOUT");
    }

    @Test
    void anUnavailableDatabase_isReportedAsSourceUnavailable() {
        when(queries.findSystems(any(), any(), anyLong(), anyInt()))
                .thenThrow(new DataAccessResourceFailureException("down"));
        when(queries.findRules(any(), anyBoolean(), anyLong(), anyInt()))
                .thenThrow(new CannotCreateTransactionException("no connection"));

        assertError(() -> systemTools.findSystems(null, null, null, null), ToolErrorCodes.SOURCE_UNAVAILABLE);
        assertError(() -> ruleTools.findRules(null, null, null, null), ToolErrorCodes.SOURCE_UNAVAILABLE);
    }

    @Test
    void aBusinessError_isPassedOnUnchanged() {
        when(queries.getSystem("unknown")).thenThrow(new McpToolException(ToolErrorCodes.SYSTEM_NOT_FOUND, "none"));

        assertError(() -> systemTools.getSystem("unknown"), ToolErrorCodes.SYSTEM_NOT_FOUND);
    }

    @Test
    void everyTool_requiresTheDocumentationReadRole_unlessOpened() {
        for (Class<?> toolClass : new Class<?>[]{GovernanceMcpSystemTools.class, GovernanceMcpRuleTools.class}) {
            assertThat(toolClass.isAnnotationPresent(McpToolAccess.class)).as(toolClass.getSimpleName()).isTrue();
        }
        assertThat(McpToolAccess.class.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value())
                .isEqualTo("@governanceMcpAccess.anonymous or hasRole('governance-documentation', 'read')");
    }

    private static void assertInvalid(Runnable call) {
        assertError(call, ToolErrorCodes.INVALID_PARAMETER);
    }

    private static void assertError(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(McpToolException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }
}
