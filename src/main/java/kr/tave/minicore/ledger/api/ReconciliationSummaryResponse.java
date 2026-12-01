package kr.tave.minicore.ledger.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record ReconciliationSummaryResponse(
        long runId,
        @Schema(description = "검사 기준일", example = "2026-12-01") LocalDate throughDate,
        @Schema(description = "DAILY(하루 업무) 또는 MANUAL(직원 수동)") String trigger,
        @Schema(description = "BALANCED 또는 MISMATCH") String status,
        OffsetDateTime executedAt,
        @Schema(description = "기준일까지 받은 보험료 합 (ledger PREMIUM_IN)") long premiumInTotal,
        @Schema(description = "기준일까지 지급한 보험금 합 (ledger CLAIM_OUT)") long claimOutTotal,
        @Schema(description = "premiumInTotal - claimOutTotal") long balance,
        int mismatchCount,
        @Schema(description = "검사 항목별 통과 여부. 7개 항목을 항상 모두 포함") List<Check> checks) {

    public record Check(String type, boolean passed, int mismatchCount) {
    }
}
