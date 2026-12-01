package kr.tave.minicore.ledger;

import java.time.LocalDate;

/** 원본 기준 기대값과 ledger의 실제 값을 함께 제공한다. 누락된 쪽의 값은 null이다. */
public record ReconciliationIssue(
        Type type, String sourceType, Long sourceId, Long ledgerId,
        Long sourceContractId, Long ledgerContractId,
        Long sourceAmount, Long ledgerAmount,
        LocalDate sourcePaidOn, LocalDate ledgerOccurredOn,
        String sourceStatus, String ledgerType
) {
    public enum Type {
        MISSING_ENTRY, MISSING_SOURCE, CONTRACT_MISMATCH, AMOUNT_MISMATCH,
        DATE_MISMATCH, STATUS_MISMATCH, TYPE_MISMATCH
    }
}
