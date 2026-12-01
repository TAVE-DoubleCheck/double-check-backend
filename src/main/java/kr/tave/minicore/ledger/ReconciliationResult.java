package kr.tave.minicore.ledger;

import java.time.LocalDate;
import java.util.List;

public record ReconciliationResult(LocalDate throughDate, List<ReconciliationIssue> issues) {
    public ReconciliationResult {
        issues = List.copyOf(issues);
    }

    public boolean isBalanced() {
        return issues.isEmpty();
    }
}
