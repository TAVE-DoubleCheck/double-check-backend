package kr.tave.minicore.ledger;

public class ReconciliationException extends RuntimeException {
    private final ReconciliationResult result;
    private final long runId;

    public ReconciliationException(ReconciliationResult result, long runId) {
        super("Ledger reconciliation failed through " + result.throughDate()
                + ": " + result.issues().size() + " issues (run " + runId + ")");
        this.result = result;
        this.runId = runId;
    }

    public ReconciliationResult result() {
        return result;
    }

    /** 롤백과 별도로 저장된 실패 검사 기록 id */
    public long runId() {
        return runId;
    }
}
