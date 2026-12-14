package kr.tave.minicore.daily;

import java.time.LocalDate;

/** 다른 날짜 이동 요청이 목표보다 앞서 진행한 경우. 업무 단계 내부의 입력 오류와 구분한다. */
public class DailyWorkTargetConflictException extends IllegalArgumentException {
    private final LocalDate currentDate;

    public DailyWorkTargetConflictException(LocalDate currentDate) {
        super("Target date cannot be before business date: " + currentDate);
        this.currentDate = currentDate;
    }

    public LocalDate currentDate() { return currentDate; }
}
