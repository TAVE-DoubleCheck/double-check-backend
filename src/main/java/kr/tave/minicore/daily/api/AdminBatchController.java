package kr.tave.minicore.daily.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.daily.DailyWorkOperation;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/admin/batch/runs")
@Tag(name = "하루 처리 이력 (직원)")
public class AdminBatchController {
    private final DailyWorkHistoryService service;
    public AdminBatchController(DailyWorkHistoryService service) { this.service = service; }

    @GetMapping
    @Operation(summary = "하루 처리 시도 이력", description = "날짜별 모든 성공·실패 시도. 기본 범위는 현재 업무 날짜 다음 날부터 과거 30일")
    public PageResponse<DailyWorkRunResponse> runs(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.runs(from, to, page, size);
    }

    @GetMapping("/{date}/items")
    @Operation(summary = "날짜별 처리 건", description = "기본은 최신 시도. runId로 과거 시도 선택, step으로 업무 종류 필터. 실패 시도의 항목은 ROLLED_BACK")
    public PageResponse<DailyWorkItemResponse> items(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) @Min(1) Long runId,
            @RequestParam(required = false) DailyWorkOperation step,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.items(date, runId, step, page, size);
    }

    @PostMapping("/{date}/retry")
    @Operation(summary = "실패 날짜 재시도", description = "현재 업무 날짜의 다음 날이며 실패 이력이 있어야 함. 이미 성공한 날짜는 처리 없이 같은 성공 결과 반환")
    public DailyWorkRunResponse retry(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.retry(date);
    }
}
