package kr.tave.minicore.daily;

import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.ledger.ReconciliationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 시도 중에는 메모리에 모아 두고, 성공/실패가 확정된 경계에서 저장한다. */
@Component
public class DailyWorkTrace {
    private final JdbcTemplate jdbc;
    private final ThreadLocal<Attempt> active = new ThreadLocal<>();

    public DailyWorkTrace(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Attempt begin(LocalDate date) {
        if (active.get() != null) throw new IllegalStateException("Daily work trace already active");
        Attempt attempt = jdbc.queryForObject("""
                SELECT nextval('daily_work_run_id_seq'), clock_timestamp()
                """, (rs, i) -> new Attempt(rs.getLong(1), date, rs.getObject(2, OffsetDateTime.class)));
        active.set(attempt);
        return attempt;
    }

    public void clear() { active.remove(); }

    public void reconciliation(long id) {
        if (active.get() != null) active.get().reconciliationId = id;
    }

    /** 단계를 직접 실행하는 기존 호출에서는 추적하지 않는다. */
    public void record(DailyWorkOperation operation, long contractId, Long billId, Long ledgerId,
                       Long amount, String fromStatus, String toStatus) {
        Attempt attempt = active.get();
        if (attempt == null) return;
        if (attempt.current != operation.stage()) throw new IllegalStateException("Daily work stage mismatch");
        long customer = attempt.customers.computeIfAbsent(contractId, id -> jdbc.queryForObject(
                "SELECT user_id FROM contract WHERE id = ?", Long.class, id));
        attempt.items.add(new Item(operation, contractId, customer, billId, ledgerId, amount, fromStatus, toStatus));
    }

    public record Item(DailyWorkOperation operation, long contractId, long customerId, Long billId,
                       Long ledgerId, Long amount, String fromStatus, String toStatus) { }
    public record Step(DailyWorkStage stage, String status, int itemCount) { }
    public record Snapshot(long id, LocalDate date, OffsetDateTime startedAt, String status,
                           String failedStage, String errorCode, Long reconciliationId,
                           List<Step> steps, List<Item> items) { }

    public static final class Attempt {
        private final long id;
        private final LocalDate date;
        private final OffsetDateTime startedAt;
        private final Map<DailyWorkStage, String> stages = new EnumMap<>(DailyWorkStage.class);
        private final Map<Long, Long> customers = new HashMap<>();
        private final List<Item> items = new ArrayList<>();
        private DailyWorkStage current;
        private Long reconciliationId;

        private Attempt(long id, LocalDate date, OffsetDateTime startedAt) {
            this.id = id; this.date = date; this.startedAt = startedAt;
            for (DailyWorkStage stage : DailyWorkStage.values()) stages.put(stage, "SKIPPED");
        }
        public long id() { return id; }
        public LocalDate date() { return date; }
        public void startStage(DailyWorkStage stage) { current = stage; }
        public void completeStage() { stages.put(current, "SUCCEEDED"); current = null; }
        public Snapshot success() { return snapshot("SUCCEEDED", null, null); }

        public Snapshot failure(RuntimeException error) {
            String phase = current == null
                    ? (stages.containsValue("SUCCEEDED") ? "COMMIT" : "START") : current.name();
            stages.replaceAll((stage, status) -> "SUCCEEDED".equals(status) ? "ROLLED_BACK" : status);
            if (current != null) stages.put(current, "FAILED");
            String code = error instanceof ApiException api ? api.code().name() : "DAILY_WORK_FAILED";
            if (error instanceof ReconciliationException reconciliation) {
                code = "RECONCILIATION_FAILED";
                reconciliationId = reconciliation.runId();
            } else {
                reconciliationId = null; // 당일과 함께 롤백되는 성공 검사 id를 가리키지 않는다.
            }
            return snapshot("FAILED", phase, code);
        }

        private Snapshot snapshot(String status, String failedStage, String code) {
            List<Step> progress = java.util.Arrays.stream(DailyWorkStage.values()).map(stage -> new Step(
                    stage, stages.get(stage), (int) items.stream().filter(i -> i.operation().stage() == stage).count())).toList();
            return new Snapshot(id, date, startedAt, status, failedStage, code, reconciliationId,
                    progress, List.copyOf(items));
        }
    }
}
