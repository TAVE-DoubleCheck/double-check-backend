package kr.tave.minicore.ledger.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** 불일치 1건. expected = 원본(청구서·지급건) 기준 기대값, actual = ledger 실제값. 누락된 쪽은 null */
public record ReconciliationMismatchResponse(
        long id,
        @Schema(description = "검사 항목", example = "MISSING_ENTRY") String type,
        @Schema(description = "PREMIUM_BILL 또는 PAYOUT") String sourceType,
        long sourceId,
        Long ledgerId,
        Values expected,
        Values actual) {

    public record Values(Long contractId, Long amount, LocalDate date,
                         @Schema(description = "expected: 원본 상태 / actual: ledger 종류") String status) {
    }
}
