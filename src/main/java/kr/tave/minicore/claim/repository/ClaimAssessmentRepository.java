package kr.tave.minicore.claim.repository;

// 새 파일 (#35): 장해지급률 판정 기록 저장소 (추가만).
// 변경 (#70): 청구 상세용 전체 판정 기록 조회 추가.

import kr.tave.minicore.claim.domain.ClaimAssessment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ClaimAssessmentRepository extends JpaRepository<ClaimAssessment, Long> {

    /** 최신 판정 = 가장 큰 id (V5 ix_claim_assessment_latest 인덱스 사용) */
    Optional<ClaimAssessment> findFirstByClaimIdOrderByIdDesc(Long claimId);

    /** #70: 청구 1건의 판정 기록 전체 (오래된 순, 마지막 줄이 현재 판정) */
    List<ClaimAssessment> findByClaimIdOrderByIdAsc(Long claimId);
}
