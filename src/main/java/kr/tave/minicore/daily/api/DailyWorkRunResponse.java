package kr.tave.minicore.daily.api;

import kr.tave.minicore.daily.DailyWorkCounts;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record DailyWorkRunResponse(long runId, LocalDate date, String status, String failedStage,
                                   String errorCode, Long reconciliationRunId, DailyWorkCounts counts,
                                   List<Step> steps, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    public DailyWorkRunResponse { steps = List.copyOf(steps); }
    public record Step(String stage, String status, int itemCount) { }
}
