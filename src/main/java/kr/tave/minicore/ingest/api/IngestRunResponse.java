package kr.tave.minicore.ingest.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 적재 실행 1회 (API v0.5 C3).
 *
 * @param triggerType  STARTUP(서버 기동 때 자동) / MANUAL(직원 실행)
 * @param requestedBy  MANUAL일 때 직원 회원 id, STARTUP이면 null
 * @param businessDate 실행 당시 업무 날짜
 * @param status       RUNNING / SUCCESS / FAILED
 * @param finishedAt   실행 중이면 null
 * @param message      성공 = 적재 리포트, 실패 = 원인, 실행 중 = null
 */
public record IngestRunResponse(long runId, String triggerType, Long requestedBy, LocalDate businessDate,
                                String status, Instant startedAt, Instant finishedAt, String message,
                                List<ApiLog> apis) {

    /**
     * 공공 API별 기록.
     *
     * @param api       TERMS(약관) / PREMIUM(보험료) / COVERAGE(보장)
     * @param callCount 호출 수. 실행 중에는 지금까지 받은 응답 수
     * @param rowCount  저장한 행 수. 실행 중이거나 실패하면 0
     */
    public record ApiLog(String api, String status, int callCount, int rowCount) {
    }
}
