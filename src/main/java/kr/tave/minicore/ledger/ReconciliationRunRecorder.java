package kr.tave.minicore.ledger;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 장부 검사 결과를 reconciliation_run·reconciliation_issue에 저장한다.
 * 성공 결과는 호출자 트랜잭션에 함께 저장해 하루 업무와 같이 커밋·롤백되게 한다.
 * 실패 결과는 하루 업무 롤백에 지워지지 않도록 별도 트랜잭션으로 먼저 커밋한다.
 */
@Service
public class ReconciliationRunRecorder {
    private final JdbcTemplate jdbc;

    public ReconciliationRunRecorder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 호출자 트랜잭션에 저장한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long recordWithCaller(ReconciliationResult result, ReconciliationTrigger trigger, Long executedBy) {
        return insert(result, trigger, executedBy);
    }

    /** 호출자 트랜잭션과 무관하게 즉시 커밋한다. 호출자가 롤백돼도 기록이 남는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long recordIndependently(ReconciliationResult result, ReconciliationTrigger trigger, Long executedBy) {
        return insert(result, trigger, executedBy);
    }

    private long insert(ReconciliationResult result, ReconciliationTrigger trigger, Long executedBy) {
        Objects.requireNonNull(result, "Reconciliation result is required");
        Objects.requireNonNull(trigger, "Reconciliation trigger is required");
        Long runId = jdbc.queryForObject("""
                INSERT INTO reconciliation_run(through_date, trigger_type, status, mismatch_count,
                    premium_in_total, claim_out_total, executed_by)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, result.throughDate(), trigger.name(),
                result.isBalanced() ? "BALANCED" : "MISMATCH", result.issues().size(),
                result.premiumInTotal(), result.claimOutTotal(), executedBy);
        List<Object[]> rows = result.issues().stream().map(issue -> new Object[] {
                runId, issue.type().name(), issue.sourceType(), issue.sourceId(), issue.ledgerId(),
                issue.sourceContractId(), issue.ledgerContractId(), issue.sourceAmount(), issue.ledgerAmount(),
                issue.sourcePaidOn(), issue.ledgerOccurredOn(), issue.sourceStatus(), issue.ledgerType()
        }).toList();
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO reconciliation_issue(run_id, issue_type, source_type, source_id, ledger_id,
                        source_contract_id, ledger_contract_id, source_amount, ledger_amount,
                        source_paid_on, ledger_occurred_on, source_status, ledger_type)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, rows);
        }
        return Objects.requireNonNull(runId);
    }
}
