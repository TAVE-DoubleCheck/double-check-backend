package kr.tave.minicore.daily;

public record DailyWorkCounts(long billsIssued, long autoDebited, long overdue,
                              long lapsed, long voided, long matured) {
    public static DailyWorkCounts zero() { return new DailyWorkCounts(0, 0, 0, 0, 0, 0); }
}
