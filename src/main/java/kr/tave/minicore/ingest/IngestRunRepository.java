package kr.tave.minicore.ingest;

import kr.tave.minicore.ingest.api.IngestRunResponse;
import kr.tave.minicore.ingest.api.IngestRunResponse.ApiLog;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** ingest_run 접근 (V16). IngestRepository처럼 자동 커밋이라 적재가 롤백돼도 실행 기록은 남는다. */
@Repository
public class IngestRunRepository {

    private static final String SELECT_RUN = """
            SELECT id, trigger_type, requested_by, business_date, status, started_at, finished_at, message
              FROM ingest_run""";

    private final JdbcTemplate jdbc;

    public IngestRunRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 실행 중인 적재가 있으면 ux_ingest_run_running 위반 → DuplicateKeyException */
    long start(String triggerType, Long requestedBy) {
        return jdbc.queryForObject("""
                INSERT INTO ingest_run (trigger_type, requested_by, business_date)
                SELECT ?, ?, business_date FROM system_clock WHERE id = 1
                RETURNING id""", Long.class, triggerType, requestedBy);
    }

    void finish(long runId, boolean success, String message) {
        jdbc.update("""
                UPDATE ingest_run SET status = ?, finished_at = now(), message = ?
                 WHERE id = ? AND status = 'RUNNING'""", success ? "SUCCESS" : "FAILED", message, runId);
    }

    /** API별 기록에 남은 메시지 (성공 = 리포트, 실패 = 원인). 기록을 만들기 전에 실패했으면 null */
    String logMessage(long runId) {
        return jdbc.queryForList(
                "SELECT message FROM ingest_log WHERE ingest_run_id = ? ORDER BY id LIMIT 1", String.class, runId)
                .stream().findFirst().orElse(null);
    }

    /** 서버가 적재 도중 꺼져 RUNNING으로 남은 기록을 실패로 정리한다. 정리하지 않으면 다음 적재를 영원히 막는다 */
    int failInterrupted(String message) {
        jdbc.update("""
                UPDATE ingest_log SET status = 'FAILED', finished_at = now(), message = ?
                 WHERE status = 'RUNNING'""", message);
        return jdbc.update("""
                UPDATE ingest_run SET status = 'FAILED', finished_at = now(), message = ?
                 WHERE status = 'RUNNING'""", message);
    }

    long count() {
        return jdbc.queryForObject("SELECT count(*) FROM ingest_run", Long.class);
    }

    IngestRunResponse find(long runId) {
        return jdbc.queryForObject(SELECT_RUN + " WHERE id = ?", this::toResponse, runId);
    }

    List<IngestRunResponse> findPage(int page, int size) {
        return jdbc.query(SELECT_RUN + " ORDER BY id DESC LIMIT ? OFFSET ?", this::toResponse, size, (long) page * size);
    }

    private IngestRunResponse toResponse(ResultSet rs, int i) throws SQLException {
        long id = rs.getLong("id");
        return new IngestRunResponse(id, rs.getString("trigger_type"), (Long) rs.getObject("requested_by"),
                rs.getObject("business_date", LocalDate.class), rs.getString("status"),
                instant(rs, "started_at"), instant(rs, "finished_at"), rs.getString("message"), findLogs(id));
    }

    /** 호출 수는 끝날 때 기록되므로, 실행 중에는 저장된 원문 수로 진행 상황을 보여 준다 */
    private List<ApiLog> findLogs(long runId) {
        return jdbc.query("""
                        SELECT l.api, l.status, l.row_count,
                               CASE WHEN l.status = 'RUNNING'
                                    THEN (SELECT count(*) FROM raw_api_response r WHERE r.ingest_log_id = l.id)
                                    ELSE l.call_count END AS calls
                          FROM ingest_log l WHERE l.ingest_run_id = ? ORDER BY l.id""",
                (rs, i) -> new ApiLog(rs.getString("api"), rs.getString("status"),
                        rs.getInt("calls"), rs.getInt("row_count")), runId);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
