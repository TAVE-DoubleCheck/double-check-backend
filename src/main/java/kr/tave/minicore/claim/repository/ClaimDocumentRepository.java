package kr.tave.minicore.claim.repository;

// 새 파일 (#72): 청구 서류 정보 저장소.

import kr.tave.minicore.claim.domain.ClaimDocument;
import kr.tave.minicore.claim.domain.DocumentType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ClaimDocumentRepository extends JpaRepository<ClaimDocument, Long> {

    /** 청구 1건의 서류 (종류 이름 순) */
    List<ClaimDocument> findByClaimIdOrderByDocTypeAsc(Long claimId);

    /** 경로의 청구에 속한 서류만 (다른 청구의 서류 id를 넣어도 못 찾게) */
    Optional<ClaimDocument> findByIdAndClaimId(Long id, Long claimId);

    /** 같은 종류 서류 (업로드 때 교체 대상 찾기, uq_claim_document) */
    Optional<ClaimDocument> findByClaimIdAndDocType(Long claimId, DocumentType docType);
}
