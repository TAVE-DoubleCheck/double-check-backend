package kr.tave.minicore.claim.query;

// 새 파일 (#70): 청구·지급 조회 (API 2·5·6·15·16). 읽기 전용 트랜잭션, 아무것도 바꾸지 않는다.
//   상세(API 6)의 자동 점검은 승인과 같은 사실 수집(ClaimFactsCollector) + 같은 판정 함수(checkApproval)로 계산한다.

import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.ClaimCheck;
import kr.tave.minicore.claim.domain.ClaimEligibility;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.PayoutStatus;
import kr.tave.minicore.claim.repository.ClaimAssessmentRepository;
import kr.tave.minicore.claim.repository.ClaimHistoryRepository;
import kr.tave.minicore.claim.repository.ClaimRepository;
import kr.tave.minicore.claim.repository.PayoutRepository;
import kr.tave.minicore.claim.service.ClaimFactsCollector;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.contract.domain.Contract;
import kr.tave.minicore.contract.repository.ContractRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

/** 청구·지급 조회 */
@Service
@Transactional(readOnly = true)
public class ClaimQueryService {

    /** 계약 찾기 검색어 최소 길이: 한 글자 검색으로 전체 고객 목록이 나가지 않게 */
    public static final int SEARCH_MIN_LENGTH = 2;

    private final ClaimQueryRepository query;
    private final ClaimRepository claims;
    private final ClaimAssessmentRepository assessments;
    private final ClaimHistoryRepository histories;
    private final PayoutRepository payouts;
    private final ContractRepository contracts;
    private final ClaimFactsCollector facts;
    private final ClockService clock;

    public ClaimQueryService(ClaimQueryRepository query, ClaimRepository claims,
                             ClaimAssessmentRepository assessments, ClaimHistoryRepository histories,
                             PayoutRepository payouts, ContractRepository contracts, ClaimFactsCollector facts,
                             ClockService clock) {
        this.query = query;
        this.claims = claims;
        this.assessments = assessments;
        this.histories = histories;
        this.payouts = payouts;
        this.contracts = contracts;
        this.facts = facts;
        this.clock = clock;
    }

    /** API 2: 내 청구 목록. 남의 계약 청구는 SQL 조건(user_id)에서 빠진다 */
    public PageResponse<ClaimViews.MyClaimItem> myClaims(long userId, int page, int size) {
        return toPage(query.myClaims(userId, page, size), page, size);
    }

    /** API 5: 직원 청구 목록 */
    public PageResponse<ClaimViews.AdminClaimItem> adminClaims(ClaimStatus status, ClaimType type, int page, int size) {
        return toPage(query.adminClaims(status, type, page, size), page, size);
    }

    /** API 16: 지급 목록 */
    public PageResponse<ClaimViews.PayoutItem> payouts(PayoutStatus status, int page, int size) {
        return toPage(query.payouts(status, page, size), page, size);
    }

    /** API 15: 계약 찾기 (사망 청구 접수용). 앞뒤 공백 제거 후 2글자 미만이면 400 */
    public PageResponse<ClaimViews.ContractSearchItem> searchContracts(String q, int page, int size) {
        String keyword = q == null ? "" : q.strip();
        if (keyword.length() < SEARCH_MIN_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "검색어는 " + SEARCH_MIN_LENGTH + "글자 이상이어야 합니다 (계약번호 또는 피보험자 이름)");
        }
        return toPage(query.searchContracts(keyword, page, size), page, size);
    }

    /** API 6: 청구 상세 (직원) */
    public ClaimViews.ClaimDetail detail(long claimId) {
        Claim claim = claims.findById(claimId)
                .orElseThrow(() -> new ApiException(ErrorCode.CLAIM_NOT_FOUND, "청구 없음: " + claimId));
        Contract contract = contracts.findById(claim.getContractId()).orElseThrow(); // FK라 항상 있음
        ClaimQueryRepository.ContractNames names = query.contractNames(contract.getId()).orElseThrow();

        ClaimEligibility.ApprovalFacts approvalFacts = facts.approvalFacts(claim, contract);
        // ★ 화면의 점검 결과 = 지금 승인 버튼을 누르면 나올 결과. 승인과 같은 사실 수집·같은 판정 함수를 쓴다
        List<ClaimCheck> failed = ClaimEligibility.checkApproval(approvalFacts);
        List<ClaimViews.CheckResult> checks = Arrays.stream(ClaimCheck.values())
                .filter(c -> c.appliesTo(claim.getType())) // 종류별 대상 점검만 (사망 1·2·5·6, 장해 1·2·3·4·6)
                .map(c -> failed.contains(c)
                        ? new ClaimViews.CheckResult(c, false, c.message(), c.rejectReason())
                        : new ClaimViews.CheckResult(c, true, null, null))
                .toList();

        return new ClaimViews.ClaimDetail(
                claimInfo(claim),
                new ClaimViews.ContractInfo(contract.getId(), names.contractNo(), names.insuredName(),
                        names.productCode(), names.productShortName(), contract.getVersionId(),
                        contract.getInsuredAmount(), contract.getMonthlyPremium(), contract.getPayTermYears(),
                        contract.getContractDate(), contract.getStatus(),
                        approvalFacts.intake().statusOnAccidentDate(), contract.getBeneficiaryName(),
                        contract.getBeneficiaryRelation()),
                clock.today(), // 점검 기준일: 다른 청구가 생기거나 판정이 바뀌면 결과도 바뀐다
                checks,
                assessments.findByClaimIdOrderByIdAsc(claimId).stream()
                        .map(a -> new ClaimViews.AssessmentItem(a.getId(), a.getDisabilityRate(), a.getBasis(),
                                a.getReason(), a.getAssessedBy(), a.getAssessedOn()))
                        .toList(),
                histories.findByClaimIdOrderByIdAsc(claimId).stream()
                        .map(h -> new ClaimViews.HistoryItem(h.getFromStatus(), h.getToStatus(), h.getActorId(),
                                h.getReason(), h.getOccurredOn()))
                        .toList(),
                query.documents(claimId),
                payouts.findByClaimId(claimId)
                        .map(p -> new ClaimViews.PayoutInfo(p.getId(), p.getAmount(), p.getStatus(),
                                p.getApprovedOn(), p.getPaidOn()))
                        .orElse(null));
    }

    private static ClaimViews.ClaimInfo claimInfo(Claim c) {
        return new ClaimViews.ClaimInfo(c.getId(), c.getType(), c.getStatus(), c.getAccidentDate(),
                c.getAccidentDescription(), c.getClaimantName(), c.getClaimantRelation(), c.getIntakeChannel(),
                c.getReceivedOn(), c.getDecidedOn(), c.getRejectReason(), c.getRejectMemo());
    }

    private static <T> PageResponse<T> toPage(ClaimQueryRepository.Page<T> p, int page, int size) {
        return new PageResponse<>(p.items(), page, size, p.total());
    }
}
