package kr.tave.minicore.ledger.api;

import io.swagger.v3.oas.annotations.media.Schema;

/** 계약별 대사: 납입 완료 청구서 합 vs ledger 입금 합 */
public record ContractReconciliationResponse(
        long contractId,
        @Schema(description = "기준일까지 PAID 청구서 금액 합") long paidBillTotal,
        @Schema(description = "기준일까지 ledger PREMIUM_IN 합") long ledgerIncomeTotal,
        @Schema(description = "paidBillTotal - ledgerIncomeTotal") long difference,
        boolean matched) {
}
