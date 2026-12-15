package kr.tave.minicore.daily.api;

public record DailyWorkItemResponse(long id, long runId, String stage, String step, String outcome,
                                    long contractId, long customerId, Long billId, Long ledgerId,
                                    Long amount, String fromStatus, String toStatus) { }
