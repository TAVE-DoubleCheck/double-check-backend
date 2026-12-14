package kr.tave.minicore.clock.api;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.daily.DailyWorkException;
import kr.tave.minicore.daily.DailyWorkService;
import kr.tave.minicore.daily.DailyWorkTargetConflictException;
import kr.tave.minicore.ledger.ReconciliationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class ClockAdvanceService {
    private static final Logger log = LoggerFactory.getLogger(ClockAdvanceService.class);
    private final ClockService clock;
    private final DailyWorkService daily;

    public ClockAdvanceService(ClockService clock, DailyWorkService daily) {
        this.clock = clock;
        this.daily = daily;
    }

    /** 기간 전체를 하나의 트랜잭션으로 묶지 않는다. 재전송도 최초 from 기준 목표를 유지한다. */
    @Transactional(propagation = Propagation.NEVER)
    public ClockAdvanceResponse advance(ClockAdvanceRequest request) {
        LocalDate target;
        try {
            target = request.days() != null ? request.from().plusDays(request.days())
                    : request.from().plusMonths(request.months());
        } catch (DateTimeException exception) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "계산 가능한 날짜 범위를 벗어났습니다.");
        }
        LocalDate current = clock.today();
        if (current.isBefore(request.from()) || current.isAfter(target)) {
            throw conflict(request.from(), target, current);
        }
        try {
            daily.advanceTo(target);
        } catch (DailyWorkTargetConflictException exception) {
            throw conflict(request.from(), target, exception.currentDate());
        } catch (DailyWorkException exception) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("from", request.from());
            details.put("targetDate", target);
            details.put("failedDate", exception.failedDate());
            details.put("stoppedAt", exception.failedDate().minusDays(1));
            if (exception.getCause() instanceof ReconciliationException reconciliation) {
                details.put("runId", reconciliation.runId());
                throw new ApiException(ErrorCode.RECONCILIATION_FAILED,
                        "장부 검사 불일치로 날짜 이동을 중단했습니다.", details);
            }
            log.error("하루 업무 처리 실패: {}", exception.failedDate(), exception);
            throw new ApiException(ErrorCode.DAILY_WORK_FAILED,
                    "하루 업무 처리 중 오류가 발생했습니다. 완료된 날짜는 유지됩니다.", details);
        }
        return new ClockAdvanceResponse(request.from(), target);
    }

    private ApiException conflict(LocalDate from, LocalDate target, LocalDate current) {
        return new ApiException(ErrorCode.CLOCK_ADVANCE_CONFLICT,
                "현재 업무 날짜와 이동 요청이 맞지 않습니다. 날짜를 다시 조회하세요.",
                Map.of("from", from, "targetDate", target, "currentDate", current));
    }
}
