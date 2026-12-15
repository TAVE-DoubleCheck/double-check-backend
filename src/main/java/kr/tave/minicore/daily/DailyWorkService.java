package kr.tave.minicore.daily;

import jakarta.persistence.EntityManager;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class DailyWorkService {
    private static final Logger log = LoggerFactory.getLogger(DailyWorkService.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate dayTransaction;
    private final DailyWorkTrace trace;
    private final DailyWorkHistoryRecorder history;
    private final EntityManager entityManager;
    private final Map<DailyWorkStage, DailyWorkStep> steps = new EnumMap<>(DailyWorkStage.class);

    public DailyWorkService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                            List<DailyWorkStep> registeredSteps, DailyWorkTrace trace,
                            DailyWorkHistoryRecorder history, EntityManager entityManager) {
        this.jdbc = jdbc;
        this.dayTransaction = new TransactionTemplate(transactionManager);
        this.dayTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.trace = trace;
        this.history = history;
        this.entityManager = entityManager;
        for (DailyWorkStep step : registeredSteps) {
            DailyWorkStage stage = Objects.requireNonNull(step.stage(), "Daily work stage is required");
            if (steps.putIfAbsent(stage, step) != null) {
                throw new IllegalArgumentException("Duplicate daily work stage: " + stage);
            }
        }
    }

    /**
     * 목표 날짜까지 하루씩 처리한다. 같은 날짜는 아무 작업도 하지 않는다.
     * 전체 기간을 묶는 외부 트랜잭션은 허용하지 않는다.
     */
    @Transactional(propagation = Propagation.NEVER)
    public LocalDate advanceTo(LocalDate targetDate) {
        Objects.requireNonNull(targetDate, "Target date is required");
        boolean firstDay = true;
        while (true) {
            DayResult result = executeDay(targetDate, firstDay, false);
            if (!result.advanced()) return targetDate;
            firstDay = false;
        }
    }

    /** 실패한 다음 날만 재실행한다. 이미 성공한 날짜는 같은 성공 기록을 반환한다. */
    @Transactional(propagation = Propagation.NEVER)
    public long retryDate(LocalDate date) {
        Objects.requireNonNull(date, "Retry date is required");
        return Objects.requireNonNull(executeDay(date, true, true).runId());
    }

    private record DayResult(boolean advanced, Long runId) { }

    private DayResult executeDay(LocalDate targetDate, boolean rejectPast, boolean retry) {
        DailyWorkTrace.Attempt[] attempt = {null};
        try {
            return Objects.requireNonNull(dayTransaction.execute(status -> {
                // 매일 잠금을 얻은 후 다시 읽는다. 다른 요청이 처리한 날짜를 중복 실행하지 않는다.
                LocalDate current = jdbc.queryForObject(
                        "SELECT business_date FROM system_clock WHERE id = 1 FOR UPDATE", LocalDate.class);
                if (current == null) {
                    throw new IllegalStateException("Business date is missing");
                }
                if (retry) {
                    var previous = jdbc.queryForList("""
                            SELECT id, status FROM daily_work_run WHERE business_date = ? ORDER BY id DESC LIMIT 1
                            """, targetDate);
                    if (previous.isEmpty()) throw new ApiException(ErrorCode.BATCH_RUN_NOT_FOUND, "해당 날짜의 처리 이력이 없습니다.");
                    var successful = jdbc.queryForList("""
                            SELECT id FROM daily_work_run WHERE business_date = ? AND status = 'SUCCEEDED'
                            """, Long.class, targetDate);
                    if (!current.isBefore(targetDate) && !successful.isEmpty()) return new DayResult(false, successful.get(0));
                    if (!targetDate.equals(current.plusDays(1)) || !"FAILED".equals(previous.get(0).get("status"))) {
                        throw new ApiException(ErrorCode.BATCH_RETRY_NOT_ALLOWED, "실패한 다음 업무 날짜만 재시도할 수 있습니다.");
                    }
                }
                if (rejectPast && targetDate.isBefore(current)) {
                    throw new DailyWorkTargetConflictException(current);
                }
                if (!current.isBefore(targetDate)) {
                    return new DayResult(false, null);
                }
                requireAllSteps();
                LocalDate next = current.plusDays(1);
                attempt[0] = trace.begin(next);
                try {
                    jdbc.update("UPDATE system_clock SET business_date = ? WHERE id = 1", next);
                    for (DailyWorkStage stage : DailyWorkStage.values()) {
                        attempt[0].startStage(stage);
                        steps.get(stage).execute(next);
                        entityManager.flush();
                        attempt[0].completeStage();
                    }
                } catch (RuntimeException exception) {
                    // 시계 행 잠금을 유지한 채 독립 커밋해, 동시 재시도보다 실패 기록이 먼저 확정된다.
                    throw failure(attempt[0], exception);
                }
                // 성공 이력 저장 오류는 밖에서 롤백을 마친 뒤 실패로 기록한다. 같은 id 잠금 대기를 피한다.
                history.success(attempt[0].success());
                return new DayResult(true, attempt[0].id());
            }));
        } catch (DailyWorkException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            // 단계 실행 이후 커밋 오류도 가능한 경우 기록한다. 기존 성공 id는 덮어쓰지 않는다.
            if (attempt[0] != null) {
                try {
                    // DB에는 커밋됐지만 응답만 유실됐다면, 원자적으로 남은 성공 이력으로 확인한다.
                    if (history.committed(attempt[0].id())) return new DayResult(true, attempt[0].id());
                } catch (RuntimeException verificationError) {
                    exception.addSuppressed(verificationError);
                }
                throw failure(attempt[0], exception);
            }
            throw exception;
        } finally {
            trace.clear();
        }
    }

    private DailyWorkException failure(DailyWorkTrace.Attempt attempt, RuntimeException exception) {
        Long id = null;
        try {
            id = history.failure(attempt.failure(exception));
        } catch (RuntimeException recordingError) {
            exception.addSuppressed(recordingError);
            log.error("하루 처리 실패 이력 저장 실패: {}", attempt.date(), recordingError);
        }
        return new DailyWorkException(attempt.date(), exception, id);
    }

    private void requireAllSteps() {
        for (DailyWorkStage stage : DailyWorkStage.values()) {
            if (!steps.containsKey(stage)) {
                throw new IllegalStateException("Daily work stage is not implemented: " + stage);
            }
        }
    }
}
