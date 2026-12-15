package kr.tave.minicore.daily;

import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.ledger.ReconciliationException;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** 날짜 이동과 날짜별 재시도에 같은 실패 응답을 사용한다. */
public final class DailyWorkErrors {
    private DailyWorkErrors() { }

    public static ApiException response(LocalDate from, LocalDate target, DailyWorkException exception) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("from", from);
        details.put("targetDate", target);
        details.put("failedDate", exception.failedDate());
        details.put("stoppedAt", exception.failedDate().minusDays(1));
        if (exception.batchRunId() != null) details.put("batchRunId", exception.batchRunId());
        if (exception.getCause() instanceof ReconciliationException reconciliation) {
            details.put("runId", reconciliation.runId());
            return new ApiException(ErrorCode.RECONCILIATION_FAILED,
                    "장부 검사 불일치로 날짜 이동을 중단했습니다.", details);
        }
        LoggerFactory.getLogger(DailyWorkErrors.class).error("하루 업무 처리 실패: {}", exception.failedDate(), exception);
        return new ApiException(ErrorCode.DAILY_WORK_FAILED,
                "하루 업무 처리 중 오류가 발생했습니다. 완료된 날짜는 유지됩니다.", details);
    }
}
