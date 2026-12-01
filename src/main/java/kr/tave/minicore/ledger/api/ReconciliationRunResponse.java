package kr.tave.minicore.ledger.api;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 검사 실행 이력 한 줄 */
public record ReconciliationRunResponse(
        long runId, LocalDate throughDate, String trigger, String status,
        int mismatchCount, OffsetDateTime executedAt) {
}
