package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.mcp.McpToolException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.TransactionTimedOutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolCallsTest {

    @Test
    void aResultIsReturnedAsIs() {
        assertThat(ToolCalls.fromSource(() -> "result")).isEqualTo("result");
    }

    @Test
    void timeouts_areReportedAsTimeout() {
        assertCode(new QueryTimeoutException("cancelled"), "TIMEOUT");
        assertCode(new TransactionTimedOutException("timed out"), "TIMEOUT");
    }

    @Test
    void failuresToReachTheDatabase_areReportedAsRetryable() {
        assertCode(new DataAccessResourceFailureException("down"), ToolErrorCodes.SOURCE_UNAVAILABLE);
        assertCode(new CannotCreateTransactionException("no connection"), ToolErrorCodes.SOURCE_UNAVAILABLE);
        assertCode(new TransientDataAccessResourceException("transient"), ToolErrorCodes.SOURCE_UNAVAILABLE);
        assertCode(new TransactionSystemException("commit failed"), ToolErrorCodes.SOURCE_UNAVAILABLE);
    }

    @Test
    void permanentFaults_arePassedOnForTheStarterToReportAsInternalError() {
        RuntimeException fault = new BadSqlGrammarException("task", "select", new java.sql.SQLException("syntax"));
        assertThatThrownBy(() -> ToolCalls.fromSource(() -> {
            throw fault;
        })).isSameAs(fault);
        RuntimeException integrity = new DataIntegrityViolationException("constraint");
        assertThatThrownBy(() -> ToolCalls.fromSource(() -> {
            throw integrity;
        })).isSameAs(integrity);
    }

    private static void assertCode(RuntimeException failure, String code) {
        assertThatThrownBy(() -> ToolCalls.fromSource(() -> {
            throw failure;
        })).isInstanceOfSatisfying(McpToolException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }
}
