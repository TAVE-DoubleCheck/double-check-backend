package kr.tave.minicore.claim.service;

// 새 파일 (#70): 승인 점검에 넣을 사실을 DB에서 모은다. ClaimReviewService(#35)에 있던 approvalFacts·beneficiaryMatches를 옮김.
//   승인(ClaimReviewService.approve)과 청구 상세 화면(ClaimQueryService.detail)이 같은 코드로 사실을 모은다
//   → 화면에 보이는 「자동 점검 결과」와 실제 승인 결과가 어긋나지 않는다.

import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.ClaimAssessment;
import kr.tave.minicore.claim.domain.ClaimEligibility;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.repository.ClaimAssessmentRepository;
import kr.tave.minicore.claim.repository.ClaimRepository;
import kr.tave.minicore.contract.domain.Contract;
import kr.tave.minicore.contract.service.ContractStatusService;
import org.springframework.stereotype.Component;

/** 승인 점검용 사실 수집 */
@Component
public class ClaimFactsCollector {

    private final ClaimRepository claims;
    private final ClaimAssessmentRepository assessments;
    private final ContractStatusService contractStatus;

    public ClaimFactsCollector(ClaimRepository claims, ClaimAssessmentRepository assessments,
                               ContractStatusService contractStatus) {
        this.claims = claims;
        this.assessments = assessments;
        this.contractStatus = contractStatus;
    }

    /** 승인 시점에 사실을 다시 모은다 (접수 때 값을 믿지 않음) */
    public ClaimEligibility.ApprovalFacts approvalFacts(Claim claim, Contract contract) {
        ClaimEligibility.IntakeFacts intake = new ClaimEligibility.IntakeFacts(
                claim.getType(),
                claim.getAccidentDate(),
                contractStatus.statusOn(contract.getId(), claim.getAccidentDate()).orElse(null), // 사고일 당시 상태
                contract.getContractDate(),
                contract.getPayTermYears(),
                claims.existsByContractIdAndTypeAndStatusNotAndIdNot( // 자기 자신은 빼고 중복 확인
                        contract.getId(), claim.getType(), ClaimStatus.REJECTED, claim.getId()));
        Integer latestRate = assessments.findFirstByClaimIdOrderByIdDesc(claim.getId())
                .map(ClaimAssessment::getDisabilityRate).orElse(null); // 최신 판정 (없으면 null → 점검 4 실패)
        return new ClaimEligibility.ApprovalFacts(intake, latestRate, beneficiaryMatches(claim, contract));
    }

    /** 점검 5: 청구인 이름·관계가 가입 때 정한 수익자와 같은가 (앞뒤 공백 무시) */
    static boolean beneficiaryMatches(Claim claim, Contract contract) {
        return claim.getClaimantName().strip().equals(contract.getBeneficiaryName().strip())
                && claim.getClaimantRelation().name().equals(contract.getBeneficiaryRelation());
    }
}
