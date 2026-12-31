package kr.tave.minicore.claim.api;

// 새 파일 (#33): 직원 청구 API. 사망 청구 대리 접수.
// 변경 (#35): 심사 시작·장해지급률 판정 기록·승인·거절 4개 추가.
//   /api/admin/** 는 SecurityConfig(BE B)가 ADMIN만 통과시킨다. 처리 직원은 로그인 계정으로 기록.
// 변경 (#70): 청구 목록(API 5)·상세(API 6) GET 추가.
// 변경 (#40): 사망 접수 응답에 eventCodes [CLAIM_SUBMITTED].

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.ClaimAssessment;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.ClaimantRelation;
import kr.tave.minicore.claim.query.ClaimQueryService;
import kr.tave.minicore.claim.query.ClaimViews;
import kr.tave.minicore.claim.service.ClaimIntakeService;
import kr.tave.minicore.claim.service.ClaimReviewService;
import kr.tave.minicore.common.web.PageResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

@Tag(name = "청구 (직원)", description = "사망 청구 대리 접수·심사")
@RestController
@RequestMapping("/api/admin/claims")
public class AdminClaimController {

    private final ClaimIntakeService intake;
    private final ClaimReviewService review;
    private final ClaimQueryService query;

    public AdminClaimController(ClaimIntakeService intake, ClaimReviewService review, ClaimQueryService query) {
        this.intake = intake;
        this.review = review;
        this.query = query;
    }

    @Operation(summary = "청구 목록 (직원)",
            description = "status·type 필터(생략하면 전체), 최신 접수 순. 피보험자·청구인·접수 경로·서류 수 포함")
    @GetMapping
    public PageResponse<ClaimViews.AdminClaimItem> list(@RequestParam(required = false) ClaimStatus status,
                                                        @RequestParam(required = false) ClaimType type,
                                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return query.adminClaims(status, type, page, size);
    }

    @Operation(summary = "청구 상세 (직원)",
            description = "청구 + 가입 시점 계약 + 자동 점검 결과(지금 승인하면 나올 결과, checkedOn 기준) + 판정 기록 + 이력 "
                    + "+ 서류 정보 + 지급건(사망 승인 후). 없는 청구 404 CLAIM_NOT_FOUND")
    @GetMapping("/{claimId}")
    public ClaimViews.ClaimDetail detail(@PathVariable long claimId) {
        return query.detail(claimId);
    }

    @Operation(summary = "사망 청구 대리 접수 (직원)",
            description = "유족 대신 직원이 접수. 사망일 당시 계약 상태로 보장 여부를 판단합니다. "
                    + "수익자 일치는 심사 때 확인. 점검 실패 시 409 CLAIM_NOT_ACCEPTABLE")
    @PostMapping
    public ResponseEntity<ClaimResponse> receiveDeath(@AuthenticationPrincipal LoginUser staff,
                                                      @Valid @RequestBody DeathClaimRequest req) {
        Claim claim = intake.receiveDeath(staff, req.contractId(), req.deathDate(), req.claimantName(),
                ClaimantRelation.from(req.claimantRelation()));
        return ResponseEntity.created(URI.create("/api/admin/claims/" + claim.getId()))
                .body(ClaimResponse.received(claim)); // #40: 접수 이름표 포함
    }

    @Operation(summary = "심사 시작", description = "RECEIVED → REVIEWING. 그 밖의 상태면 409 INVALID_CLAIM_STATUS")
    @PostMapping("/{claimId}/review")
    public ClaimResponse startReview(@AuthenticationPrincipal LoginUser staff, @PathVariable long claimId) {
        return ClaimResponse.from(review.startReview(claimId, staff.id()));
    }

    @Operation(summary = "장해지급률 판정 기록 추가",
            description = "심사 중인 장해 청구만. 고치지 않고 새 기록을 추가하며 가장 최근 기록이 현재 값. 50 이상이면 승인 시 점검 4 통과")
    @PostMapping("/{claimId}/assessments")
    public ResponseEntity<AssessmentResponse> addAssessment(@AuthenticationPrincipal LoginUser staff,
                                                            @PathVariable long claimId,
                                                            @Valid @RequestBody AssessmentRequest req) {
        ClaimAssessment a = review.addAssessment(claimId, staff.id(), req.disabilityRate(), req.basis(), req.reason());
        return ResponseEntity.created(URI.create("/api/admin/claims/" + claimId + "/assessments/" + a.getId()))
                .body(AssessmentResponse.from(a));
    }

    @Operation(summary = "청구 승인",
            description = "자동 점검 6가지를 다시 확인. 사망 → 지급건(PENDING) 생성 / 장해 → CLOSED + 계약 납입면제. "
                    + "점검 실패 409 CLAIM_CHECK_FAILED(details.failedChecks), 동시 처리 409 CONCURRENT_UPDATE")
    @PostMapping("/{claimId}/approve")
    public ClaimDecisionResponse approve(@AuthenticationPrincipal LoginUser staff, @PathVariable long claimId) {
        return ClaimDecisionResponse.approved(review.approve(claimId, staff.id()));
    }

    @Operation(summary = "청구 거절", description = "사유 필수 (7개 중 하나), 메모 선택. 거절 후 같은 종류로 다시 청구 가능")
    @PostMapping("/{claimId}/reject")
    public ClaimDecisionResponse reject(@AuthenticationPrincipal LoginUser staff, @PathVariable long claimId,
                                        @Valid @RequestBody RejectRequest req) {
        return ClaimDecisionResponse.rejected(review.reject(claimId, staff.id(), req.reason(), req.memo()));
    }
}
