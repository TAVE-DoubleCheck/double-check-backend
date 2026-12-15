package kr.tave.minicore.daily;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DailyWorkHistoryRecorder {
    private final JdbcTemplate jdbc;
    public DailyWorkHistoryRecorder(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(propagation = Propagation.MANDATORY)
    public long success(DailyWorkTrace.Snapshot snapshot) { return insert(snapshot); }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long failure(DailyWorkTrace.Snapshot snapshot) { return insert(snapshot); }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean committed(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM daily_work_run WHERE id = ? AND status = 'SUCCEEDED')", Boolean.class, id));
    }

    private long insert(DailyWorkTrace.Snapshot s) {
        // 커밋 응답이 유실된 경우에도 이미 확정된 성공 기록을 실패로 덮어쓰지 않는다.
        int inserted = jdbc.update("""
                INSERT INTO daily_work_run(id, business_date, status, failed_stage, error_code,
                    reconciliation_run_id, started_at)
                VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT(id) DO NOTHING
                """, s.id(), s.date(), s.status(), s.failedStage(), s.errorCode(), s.reconciliationId(), s.startedAt());
        if (inserted == 0) return s.id();
        jdbc.batchUpdate("""
                INSERT INTO daily_work_step(run_id, stage, position, status, item_count) VALUES (?, ?, ?, ?, ?)
                """, s.steps().stream().map(step -> new Object[]{s.id(), step.stage().name(),
                step.stage().ordinal(), step.status(), step.itemCount()}).toList());
        if (!s.items().isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO daily_work_item(run_id, stage, operation, contract_id, customer_id,
                        bill_id, ledger_id, amount, from_status, to_status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, s.items().stream().map(item -> new Object[]{s.id(), item.operation().stage().name(),
                    item.operation().name(), item.contractId(), item.customerId(), item.billId(), item.ledgerId(),
                    item.amount(), item.fromStatus(), item.toStatus()}).toList());
        }
        return s.id();
    }
}
