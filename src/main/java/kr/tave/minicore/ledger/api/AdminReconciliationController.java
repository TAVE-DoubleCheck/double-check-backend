package kr.tave.minicore.ledger.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.web.PageResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// 인증과 ADMIN 권한은 SecurityConfig의 /api/admin/** 규칙에서 검사한다.
@Tag(name = "장부 검사 (직원)", description = "ledger와 납부·지급 원본 대사 결과 실행·조회")
@RestController
@RequestMapping("/api/admin/reconciliation")
public class AdminReconciliationController {
    private final ReconciliationAdminService service;

    public AdminReconciliationController(ReconciliationAdminService service) {
        this.service = service;
    }

    @Operation(summary = "최신 검사 결과 요약",
            description = "가장 최근 검사(자동·수동)의 기준일, 입금·출금 합, 잔액, 불일치 건수, 항목별 통과 여부. 기록이 없으면 404")
    @GetMapping
    public ReconciliationSummaryResponse latest() {
        return service.latest();
    }

    @Operation(summary = "수동 검사 실행",
            description = "현재 업무 날짜 기준으로 검사하고 결과를 기록한다. 장부·원본은 수정하지 않는다.")
    @PostMapping("/run")
    public ReconciliationSummaryResponse run(@AuthenticationPrincipal LoginUser staff) {
        return service.runManual(staff.id());
    }

    @Operation(summary = "검사 실행 이력", description = "최신순. 하루 업무 자동 실행(DAILY)과 수동 실행(MANUAL) 포함")
    @GetMapping("/runs")
    public PageResponse<ReconciliationRunResponse> runs(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.runs(page, size);
    }

    @Operation(summary = "검사별 불일치 목록", description = "expected = 원본 기준 기대값, actual = ledger 실제값")
    @GetMapping("/runs/{runId}/mismatches")
    public PageResponse<ReconciliationMismatchResponse> mismatches(
            @PathVariable long runId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.mismatches(runId, page, size);
    }

    @Operation(summary = "계약별 대사",
            description = "현재 업무 날짜까지 계약별 납입 완료 청구서 합과 ledger 입금 합 비교. 저장하지 않고 조회 시 계산")
    @GetMapping("/contracts")
    public PageResponse<ContractReconciliationResponse> contracts(
            @RequestParam(defaultValue = "false") boolean onlyMismatch,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.contracts(onlyMismatch, page, size);
    }
}
