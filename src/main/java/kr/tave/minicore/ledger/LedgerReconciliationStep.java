package kr.tave.minicore.ledger;

import kr.tave.minicore.daily.DailyWorkStage;
import kr.tave.minicore.daily.DailyWorkStep;
import kr.tave.minicore.daily.DailyWorkTrace;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

@Component
public class LedgerReconciliationStep implements DailyWorkStep {
    private final LedgerReconciliationService service;
    private final ReconciliationRunRecorder recorder;
    private final DailyWorkTrace trace;

    public LedgerReconciliationStep(LedgerReconciliationService service, ReconciliationRunRecorder recorder,
                                    DailyWorkTrace trace) {
        this.service = service;
        this.recorder = recorder;
        this.trace = trace;
    }

    @Override
    public DailyWorkStage stage() {
        return DailyWorkStage.RECONCILIATION;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void execute(LocalDate businessDate) {
        ReconciliationResult result = service.reconcile(businessDate);
        if (result.isBalanced()) {
            // 성공 기록은 하루 업무와 함께 커밋된다. 이후 커밋이 실패하면 기록도 남지 않는다.
            trace.reconciliation(recorder.recordWithCaller(result, ReconciliationTrigger.DAILY, null));
            return;
        }
        // 실패한 날은 하루 업무가 통째로 롤백되므로 실패 기록은 먼저 별도로 커밋한다.
        long runId = recorder.recordIndependently(result, ReconciliationTrigger.DAILY, null);
        trace.reconciliation(runId);
        throw new ReconciliationException(result, runId);
    }
}
