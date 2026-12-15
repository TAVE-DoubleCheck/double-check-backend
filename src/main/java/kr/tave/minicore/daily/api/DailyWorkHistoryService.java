package kr.tave.minicore.daily.api;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.daily.DailyWorkCounts;
import kr.tave.minicore.daily.DailyWorkErrors;
import kr.tave.minicore.daily.DailyWorkException;
import kr.tave.minicore.daily.DailyWorkOperation;
import kr.tave.minicore.daily.DailyWorkService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class DailyWorkHistoryService {
    private final JdbcTemplate jdbc;
    private final ClockService clock;
    private final DailyWorkService daily;

    public DailyWorkHistoryService(JdbcTemplate jdbc, ClockService clock, DailyWorkService daily) {
        this.jdbc = jdbc; this.clock = clock; this.daily = daily;
    }

    private record Header(long id, LocalDate date, String status, String failedStage, String errorCode,
                          Long reconciliationId, OffsetDateTime started, OffsetDateTime finished) { }
    private static final org.springframework.jdbc.core.RowMapper<Header> HEADER = (rs, i) -> new Header(
            rs.getLong("id"), rs.getObject("business_date", LocalDate.class), rs.getString("status"),
            rs.getString("failed_stage"), rs.getString("error_code"), (Long) rs.getObject("reconciliation_run_id"),
            rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class));

    @Transactional(readOnly = true)
    public PageResponse<DailyWorkRunResponse> runs(LocalDate from, LocalDate to, int page, int size) {
        LocalDate end = to == null ? clock.today().plusDays(1) : to;
        LocalDate start = from == null ? end.minusDays(30) : from;
        if (start.isAfter(end)) throw new ApiException(ErrorCode.VALIDATION_ERROR, "from은 to 이후일 수 없습니다.");
        var rows = jdbc.query("""
                SELECT * FROM daily_work_run WHERE business_date BETWEEN ? AND ? ORDER BY id DESC LIMIT ? OFFSET ?
                """, HEADER, start, end, size, (long) page * size);
        long total = jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE business_date BETWEEN ? AND ?",
                Long.class, start, end);
        return new PageResponse<>(summaries(rows), page, size, total);
    }

    @Transactional(readOnly = true)
    public DailyWorkRunResponse run(long id) {
        var rows = jdbc.query("SELECT * FROM daily_work_run WHERE id = ?", HEADER, id);
        if (rows.isEmpty()) throw notFound();
        return summaries(rows).get(0);
    }

    private List<DailyWorkRunResponse> summaries(List<Header> rows) {
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(Header::id).toList();
        String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, List<DailyWorkRunResponse.Step>> steps = new HashMap<>();
        jdbc.query("SELECT * FROM daily_work_step WHERE run_id IN (" + marks + ") ORDER BY position",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> steps.computeIfAbsent(rs.getLong("run_id"),
                        id -> new ArrayList<>()).add(new DailyWorkRunResponse.Step(rs.getString("stage"),
                        rs.getString("status"), rs.getInt("item_count"))), ids.toArray());
        Map<Long, Map<String, Long>> itemCounts = new HashMap<>();
        jdbc.query("SELECT run_id, operation, count(*) AS n FROM daily_work_item WHERE run_id IN (" + marks
                        + ") GROUP BY run_id, operation", (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                        itemCounts.computeIfAbsent(rs.getLong("run_id"), id -> new HashMap<>())
                                .put(rs.getString("operation"), rs.getLong("n")), ids.toArray());
        return rows.stream().map(h -> new DailyWorkRunResponse(h.id(), h.date(), h.status(), h.failedStage(),
                h.errorCode(), h.reconciliationId(), "SUCCEEDED".equals(h.status())
                ? counts(itemCounts.getOrDefault(h.id(), Map.of())) : DailyWorkCounts.zero(),
                steps.getOrDefault(h.id(), List.of()), h.started(), h.finished())).toList();
    }

    @Transactional(readOnly = true)
    public PageResponse<DailyWorkItemResponse> items(LocalDate date, Long requestedRun,
                                                    DailyWorkOperation step, int page, int size) {
        var ids = requestedRun == null
                ? jdbc.queryForList("SELECT id FROM daily_work_run WHERE business_date = ? ORDER BY id DESC LIMIT 1", Long.class, date)
                : jdbc.queryForList("SELECT id FROM daily_work_run WHERE business_date = ? AND id = ?", Long.class, date, requestedRun);
        if (ids.isEmpty()) throw notFound();
        long run = ids.get(0);
        String filter = step == null ? "" : " AND i.operation = ?";
        List<Object> args = new ArrayList<>(List.of(run));
        if (step != null) args.add(step.name());
        long total = jdbc.queryForObject("SELECT count(*) FROM daily_work_item i WHERE i.run_id = ?" + filter,
                Long.class, args.toArray());
        args.add(size); args.add((long) page * size);
        var rows = jdbc.query("""
                SELECT i.*, r.status AS run_status FROM daily_work_item i JOIN daily_work_run r ON r.id = i.run_id
                WHERE i.run_id = ?
                """ + filter + " ORDER BY i.id LIMIT ? OFFSET ?", (rs, i) -> new DailyWorkItemResponse(
                rs.getLong("id"), rs.getLong("run_id"), rs.getString("stage"), rs.getString("operation"),
                "SUCCEEDED".equals(rs.getString("run_status")) ? "COMMITTED" : "ROLLED_BACK",
                rs.getLong("contract_id"), rs.getLong("customer_id"), (Long) rs.getObject("bill_id"),
                (Long) rs.getObject("ledger_id"), (Long) rs.getObject("amount"),
                rs.getString("from_status"), rs.getString("to_status")), args.toArray());
        return new PageResponse<>(rows, page, size, total);
    }

    @Transactional(readOnly = true)
    public DailyWorkCounts counts(LocalDate from, LocalDate to) {
        Map<String, Long> values = new HashMap<>();
        jdbc.query("""
                SELECT i.operation, count(*) AS n FROM daily_work_item i JOIN daily_work_run r ON r.id = i.run_id
                WHERE r.status = 'SUCCEEDED' AND r.business_date > ? AND r.business_date <= ? GROUP BY i.operation
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> values.put(rs.getString("operation"), rs.getLong("n")), from, to);
        return counts(values);
    }

    @Transactional(propagation = Propagation.NEVER)
    public DailyWorkRunResponse retry(LocalDate date) {
        try {
            return run(daily.retryDate(date));
        } catch (DailyWorkException exception) {
            throw DailyWorkErrors.response(date.minusDays(1), date, exception);
        }
    }

    private DailyWorkCounts counts(Map<String, Long> counts) {
        return new DailyWorkCounts(counts.getOrDefault("BILL_ISSUE", 0L), counts.getOrDefault("AUTO_DEBIT", 0L),
                counts.getOrDefault("OVERDUE", 0L), counts.getOrDefault("LAPSE", 0L),
                counts.getOrDefault("VOID", 0L), counts.getOrDefault("MATURITY", 0L));
    }

    private ApiException notFound() { return new ApiException(ErrorCode.BATCH_RUN_NOT_FOUND, "하루 처리 이력이 없습니다."); }
}
