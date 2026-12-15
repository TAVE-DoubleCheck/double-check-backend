package kr.tave.minicore.daily;

public enum DailyWorkOperation {
    BILL_ISSUE(DailyWorkStage.BILLING), AUTO_DEBIT(DailyWorkStage.AUTO_DEBIT),
    OVERDUE(DailyWorkStage.LAPSE), LAPSE(DailyWorkStage.LAPSE), VOID(DailyWorkStage.LAPSE),
    MATURITY(DailyWorkStage.MATURITY);

    private final DailyWorkStage stage;
    DailyWorkOperation(DailyWorkStage stage) { this.stage = stage; }
    public DailyWorkStage stage() { return stage; }
}
