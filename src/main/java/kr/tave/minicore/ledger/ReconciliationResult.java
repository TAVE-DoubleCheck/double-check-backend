package kr.tave.minicore.ledger;

import java.time.LocalDate;
import java.util.List;

/** premiumInTotal·claimOutTotal은 기준일까지의 ledger 입금·출금 합계이다. */
public record ReconciliationResult(LocalDate throughDate, long premiumInTotal, long claimOutTotal,
                                   List<ReconciliationIssue> issues) {
    public ReconciliationResult {
        issues = List.copyOf(issues);
    }

    public boolean isBalanced() {
        return issues.isEmpty();
    }
}
