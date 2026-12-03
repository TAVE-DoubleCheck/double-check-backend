package kr.tave.minicore.ledger.api;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.ledger.LedgerReconciliationService;
import kr.tave.minicore.ledger.ReconciliationIssue;
import kr.tave.minicore.ledger.ReconciliationResult;
import kr.tave.minicore.ledger.ReconciliationRunRecorder;
import kr.tave.minicore.ledger.ReconciliationTrigger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 직원용 장부 검사 실행·조회. 검사는 원본·ledger를 읽기만 하고 결과 기록만 추가한다. */
@Service
public class ReconciliationAdminService {
    private final JdbcTemplate jdbc;
    private final ClockService clock;
    private final LedgerReconciliationService reconciliation;
    private final ReconciliationRunRecorder recorder;

    public ReconciliationAdminService(JdbcTemplate jdbc, ClockService clock,
                                      LedgerReconciliationService reconciliation, ReconciliationRunRecorder recorder) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.reconciliation = reconciliation;
        this.recorder = recorder;
    }

    /** 현재 업무 날짜 기준 수동 검사. 불일치가 있어도 기록을 남기고 결과를 반환한다. */
    @Transactional
    public ReconciliationSummaryResponse runManual(long staffId) {
        ReconciliationResult result = reconciliation.reconcile(clock.today());
        long runId = recorder.recordWithCaller(result, ReconciliationTrigger.MANUAL, staffId);
        return summary(runId);
    }

    @Transactional(readOnly = true)
    public ReconciliationSummaryResponse latest() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM reconciliation_run ORDER BY id DESC LIMIT 1", Long.class);
        if (ids.isEmpty()) {
            throw new ApiException(ErrorCode.RECONCILIATION_RUN_NOT_FOUND, "아직 장부 검사 기록이 없습니다.");
        }
        return summary(ids.get(0));
    }

    @Transactional(readOnly = true)
    public PageResponse<ReconciliationRunResponse> runs(int page, int size) {
        List<ReconciliationRunResponse> items = jdbc.query("""
                SELECT id, through_date, trigger_type, status, mismatch_count, executed_at
                FROM reconciliation_run ORDER BY id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> new ReconciliationRunResponse(rs.getLong("id"),
                        rs.getObject("through_date", LocalDate.class), rs.getString("trigger_type"),
                        rs.getString("status"), rs.getInt("mismatch_count"),
                        rs.getObject("executed_at", OffsetDateTime.class)),
                size, (long) page * size);
        long total = jdbc.queryForObject("SELECT count(*) FROM reconciliation_run", Long.class);
        return new PageResponse<>(items, page, size, total);
    }

    @Transactional(readOnly = true)
    public PageResponse<ReconciliationMismatchResponse> mismatches(long runId, int page, int size) {
        requireRun(runId);
        List<ReconciliationMismatchResponse> items = jdbc.query("""
                SELECT * FROM reconciliation_issue WHERE run_id = ? ORDER BY id LIMIT ? OFFSET ?
                """, MISMATCH_MAPPER, runId, size, (long) page * size);
        long total = jdbc.queryForObject(
                "SELECT count(*) FROM reconciliation_issue WHERE run_id = ?", Long.class, runId);
        return new PageResponse<>(items, page, size, total);
    }

    /** 현재 업무 날짜 기준으로 그때그때 계산한다. 저장하지 않는다. */
    @Transactional(readOnly = true)
    public PageResponse<ContractReconciliationResponse> contracts(boolean onlyMismatch, int page, int size) {
        LocalDate today = clock.today();
        List<ContractReconciliationResponse> items = jdbc.query(CONTRACTS_SQL + " ORDER BY contract_id LIMIT ? OFFSET ?",
                (rs, i) -> {
                    long bills = rs.getLong("paid_bill_total");
                    long income = rs.getLong("ledger_income_total");
                    return new ContractReconciliationResponse(rs.getLong("contract_id"), bills, income,
                            bills - income, bills == income);
                }, today, today, onlyMismatch, size, (long) page * size);
        long total = jdbc.queryForObject("SELECT count(*) FROM (" + CONTRACTS_SQL + ") t",
                Long.class, today, today, onlyMismatch);
        return new PageResponse<>(items, page, size, total);
    }

    private static final String CONTRACTS_SQL = """
            WITH bills AS (
                SELECT contract_id, sum(amount) AS total FROM premium_bill
                WHERE status = 'PAID' AND paid_on <= ? GROUP BY contract_id
            ), income AS (
                SELECT contract_id, sum(amount) AS total FROM ledger
                WHERE type = 'PREMIUM_IN' AND occurred_on <= ? GROUP BY contract_id
            ), compared AS (
                SELECT coalesce(b.contract_id, i.contract_id) AS contract_id,
                       coalesce(b.total, 0) AS paid_bill_total, coalesce(i.total, 0) AS ledger_income_total
                FROM bills b FULL JOIN income i ON i.contract_id = b.contract_id
            )
            SELECT * FROM compared WHERE NOT ? OR paid_bill_total <> ledger_income_total
            """;

    private ReconciliationSummaryResponse summary(long runId) {
        record Run(LocalDate throughDate, String trigger, String status, int mismatchCount,
                   long premiumIn, long claimOut, OffsetDateTime executedAt) { }
        Run run = jdbc.query("SELECT * FROM reconciliation_run WHERE id = ?", (rs, i) -> new Run(
                rs.getObject("through_date", LocalDate.class), rs.getString("trigger_type"), rs.getString("status"),
                rs.getInt("mismatch_count"), rs.getLong("premium_in_total"), rs.getLong("claim_out_total"),
                rs.getObject("executed_at", OffsetDateTime.class)), runId).stream().findFirst()
                .orElseThrow(() -> runNotFound(runId));
        Map<String, Integer> counts = jdbc.query("""
                SELECT issue_type, count(*) AS n FROM reconciliation_issue WHERE run_id = ? GROUP BY issue_type
                """, (rs, i) -> Map.entry(rs.getString("issue_type"), rs.getInt("n")), runId)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        List<ReconciliationSummaryResponse.Check> checks = Arrays.stream(ReconciliationIssue.Type.values())
                .map(type -> {
                    int n = counts.getOrDefault(type.name(), 0);
                    return new ReconciliationSummaryResponse.Check(type.name(), n == 0, n);
                }).toList();
        return new ReconciliationSummaryResponse(runId, run.throughDate(), run.trigger(), run.status(),
                run.executedAt(), run.premiumIn(), run.claimOut(), run.premiumIn() - run.claimOut(),
                run.mismatchCount(), checks);
    }

    private void requireRun(long runId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM reconciliation_run WHERE id = ?)", Boolean.class, runId);
        if (!Boolean.TRUE.equals(exists)) {
            throw runNotFound(runId);
        }
    }

    private static ApiException runNotFound(long runId) {
        return new ApiException(ErrorCode.RECONCILIATION_RUN_NOT_FOUND, "장부 검사 기록이 없습니다: " + runId);
    }

    private static final RowMapper<ReconciliationMismatchResponse> MISMATCH_MAPPER = (rs, i) ->
            new ReconciliationMismatchResponse(rs.getLong("id"), rs.getString("issue_type"),
                    rs.getString("source_type"), rs.getLong("source_id"), nullableLong(rs, "ledger_id"),
                    new ReconciliationMismatchResponse.Values(nullableLong(rs, "source_contract_id"),
                            nullableLong(rs, "source_amount"), rs.getObject("source_paid_on", LocalDate.class),
                            rs.getString("source_status")),
                    new ReconciliationMismatchResponse.Values(nullableLong(rs, "ledger_contract_id"),
                            nullableLong(rs, "ledger_amount"), rs.getObject("ledger_occurred_on", LocalDate.class),
                            rs.getString("ledger_type")));

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
