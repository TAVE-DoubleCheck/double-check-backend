package kr.tave.minicore.clock.api;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.daily.DailyWorkException;
import kr.tave.minicore.daily.DailyWorkService;
import kr.tave.minicore.daily.DailyWorkTargetConflictException;
import kr.tave.minicore.daily.DailyWorkErrors;
import kr.tave.minicore.daily.api.DailyWorkHistoryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Map;

@Service
public class ClockAdvanceService {
    private final ClockService clock;
    private final DailyWorkService daily;
    private final DailyWorkHistoryService history;

    public ClockAdvanceService(ClockService clock, DailyWorkService daily, DailyWorkHistoryService history) {
        this.clock = clock;
        this.daily = daily;
        this.history = history;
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
            throw DailyWorkErrors.response(request.from(), target, exception);
        }
        return new ClockAdvanceResponse(request.from(), target, history.counts(request.from(), target));
    }

    private ApiException conflict(LocalDate from, LocalDate target, LocalDate current) {
        return new ApiException(ErrorCode.CLOCK_ADVANCE_CONFLICT,
                "현재 업무 날짜와 이동 요청이 맞지 않습니다. 날짜를 다시 조회하세요.",
                Map.of("from", from, "targetDate", target, "currentDate", current));
    }
}
