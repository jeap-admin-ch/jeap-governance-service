package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.mcp.McpErrorCode;
import ch.admin.bit.jeap.mcp.McpToolException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionTimedOutException;

import java.util.function.Supplier;

import static ch.admin.bit.jeap.governance.mcp.tools.ToolErrorCodes.SOURCE_UNAVAILABLE;

/**
 * What every tool does around its query.
 */
@Slf4j
final class ToolCalls {

    private ToolCalls() {
    }

    /**
     * Tells failures to reach the governance data - which a retry can fix - apart from missing data and from unexpected
     * errors such as a faulty query, which are left to the starter's {@code INTERNAL_ERROR}. A query
     * cancelled at its timeout (see {@link QueryTimeouts}) is reported like an exceeded tool deadline.
     */
    static <T> T fromSource(Supplier<T> query) {
        try {
            return query.get();
        } catch (QueryTimeoutException | TransactionTimedOutException e) {
            log.warn("A governance query exceeded its timeout during an MCP tool call: {}", e.getMessage());
            throw new McpToolException(McpErrorCode.TIMEOUT.name(),
                    "The query took too long. Narrow the filters and try again.");
        } catch (TransientDataAccessException | DataAccessResourceFailureException | TransactionException e) {
            log.warn("Reading the governance data failed during an MCP tool call", e);
            throw new McpToolException(SOURCE_UNAVAILABLE,
                    "The governance data is currently not available. The call can be retried later.");
        }
    }
}
