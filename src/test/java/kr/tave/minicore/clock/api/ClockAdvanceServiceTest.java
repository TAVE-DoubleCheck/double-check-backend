package kr.tave.minicore.clock.api;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.daily.DailyWorkException;
import kr.tave.minicore.daily.DailyWorkService;
import kr.tave.minicore.daily.DailyWorkTargetConflictException;
import kr.tave.minicore.daily.api.DailyWorkHistoryService;
import kr.tave.minicore.daily.DailyWorkCounts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class ClockAdvanceServiceTest {
    private final ClockService clock = mock(ClockService.class);
    private final DailyWorkService daily = mock(DailyWorkService.class);
    private final DailyWorkHistoryService history = mock(DailyWorkHistoryService.class);
    private final ClockAdvanceService service = new ClockAdvanceService(clock, daily, history);
    private final LocalDate from = LocalDate.of(2027, 1, 31);

    @BeforeEach
    void prepare() {
        when(clock.today()).thenReturn(from);
        when(history.counts(any(), any())).thenReturn(DailyWorkCounts.zero());
    }

    @Test
    void calendarMonthClampsToEndOfFebruary() {
        LocalDate target = LocalDate.of(2027, 2, 28);
        when(daily.advanceTo(target)).thenReturn(target);
        assertThat(service.advance(new ClockAdvanceRequest(from, null, 1)))
                .isEqualTo(new ClockAdvanceResponse(from, target));
        verify(daily).advanceTo(target);
    }

    @Test
    void targetOverflowIsValidationErrorBeforeDailyWork() {
        assertThatThrownBy(() -> service.advance(new ClockAdvanceRequest(LocalDate.MAX, 1, null)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(daily);
    }

    @Test
    void dateChangedBetweenInitialReadAndDailyLockIsConflict() {
        when(daily.advanceTo(from.plusDays(1)))
                .thenThrow(new DailyWorkTargetConflictException(from.plusDays(2)));
        assertThatThrownBy(() -> service.advance(new ClockAdvanceRequest(from, 1, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.CLOCK_ADVANCE_CONFLICT);
                    assertThat(e.details()).containsEntry("currentDate", from.plusDays(2));
                });
    }

    @Test
    void unexpectedDailyFailureReturnsSafeDetailsWithoutInternalMessage() {
        when(daily.advanceTo(from.plusDays(3))).thenThrow(new DailyWorkException(
                from.plusDays(2), new IllegalStateException("private database diagnostic")));
        assertThatThrownBy(() -> service.advance(new ClockAdvanceRequest(from, 3, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.DAILY_WORK_FAILED);
                    assertThat(e.details()).containsEntry("failedDate", from.plusDays(2))
                            .containsEntry("stoppedAt", from.plusDays(1)).doesNotContainKey("runId");
                    assertThat(e.getMessage()).doesNotContain("private database diagnostic");
                });
    }
}
