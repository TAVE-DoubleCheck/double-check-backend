package kr.tave.minicore.ledger;

import kr.tave.minicore.daily.DailyWorkStage;
import kr.tave.minicore.daily.DailyWorkStep;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

@Component
public class LedgerReconciliationStep implements DailyWorkStep {
    private final LedgerReconciliationService service;

    public LedgerReconciliationStep(LedgerReconciliationService service) {
        this.service = service;
    }

    @Override
    public DailyWorkStage stage() {
        return DailyWorkStage.RECONCILIATION;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void execute(LocalDate businessDate) {
        ReconciliationResult result = service.reconcile(businessDate);
        if (!result.isBalanced()) {
            throw new ReconciliationException(result);
        }
    }
}
