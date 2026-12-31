package kr.tave.minicore.claim.api;

// 새 파일 (#38): 직원 지급 API. 지금은 지급 실행 1개 (지급 목록은 조회 이슈).
// 변경 (#70): 지급 목록 GET 추가 (API 16).
//   /api/admin/** 는 SecurityConfig(BE B)가 ADMIN만 통과시킨다.

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.claim.domain.PayoutStatus;
import kr.tave.minicore.claim.query.ClaimQueryService;
import kr.tave.minicore.claim.query.ClaimViews;
import kr.tave.minicore.claim.service.PayoutService;
import kr.tave.minicore.common.web.PageResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "지급 (직원)", description = "사망보험금 지급")
@RestController
@RequestMapping("/api/admin/payouts")
public class AdminPayoutController {

    private final PayoutService payouts;
    private final ClaimQueryService query;

    public AdminPayoutController(PayoutService payouts, ClaimQueryService query) {
        this.payouts = payouts;
        this.query = query;
    }

    @Operation(summary = "지급 목록", description = "status 필터(PENDING 지급 대기 / PAID 지급완료, 생략하면 전체), 최신 순")
    @GetMapping
    public PageResponse<ClaimViews.PayoutItem> list(@RequestParam(required = false) PayoutStatus status,
                                                    @RequestParam(defaultValue = "0") @Min(0) int page,
                                                    @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return query.payouts(status, page, size);
    }

    @Operation(summary = "지급 실행",
            description = "한 트랜잭션: 지급건 잠금 → PENDING 확인 → 지급건·청구 PAID → 장부 출금 → 계약 TERMINATED. "
                    + "직원 두 명이 동시에 눌러도 한 번만 지급되고, 늦은 쪽은 409 PAYOUT_ALREADY_PAID")
    @PostMapping("/{payoutId}/execute")
    public PayoutExecuteResponse execute(@AuthenticationPrincipal LoginUser staff, @PathVariable long payoutId) {
        return PayoutExecuteResponse.from(payouts.execute(payoutId, staff.id()));
    }
}
