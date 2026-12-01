package kr.tave.minicore.ledger;

public class ReconciliationException extends RuntimeException {
    private final ReconciliationResult result;

    public ReconciliationException(ReconciliationResult result) {
        super("Ledger reconciliation failed through " + result.throughDate()
                + ": " + result.issues().size() + " issues");
        this.result = result;
    }

    public ReconciliationResult result() {
        return result;
    }
}
