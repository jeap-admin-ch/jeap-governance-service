package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.db.tx.TransactionalReadReplica;
import ch.admin.bit.jeap.governance.reportdata.ReportingRule;
import ch.admin.bit.jeap.governance.reportdata.ReportingRulesPreparation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

/**
 * Prepares the report data of all rules in a read-replica transaction with a timeout, which becomes the statement
 * timeout of its queries. Without it a preparation hanging on the database would block the background thread of the
 * {@link PreparedRulesCache} for good.
 */
@Component
@RequiredArgsConstructor
public class RulesPreparationRunner {

    private final ReportingRulesPreparation rulesPreparation;

    @TransactionalReadReplica(timeoutString = QueryTimeouts.PREPARATION_READ_TIMEOUT_SECONDS)
    public List<ReportingRule> prepareAllRules(LocalDate fromDay, LocalDate toDay) {
        return rulesPreparation.prepareAllRules(fromDay, toDay);
    }
}
