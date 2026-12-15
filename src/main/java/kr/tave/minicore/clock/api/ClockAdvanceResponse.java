package kr.tave.minicore.clock.api;

import java.time.LocalDate;
import kr.tave.minicore.daily.DailyWorkCounts;

/** 요청의 고정 기준일과 도달한 목표 날짜. 이후 다른 요청에 의해 업무 날짜가 더 진행될 수 있다. */
public record ClockAdvanceResponse(LocalDate from, LocalDate to, DailyWorkCounts counts) {
    public ClockAdvanceResponse(LocalDate from, LocalDate to) { this(from, to, DailyWorkCounts.zero()); }
}
