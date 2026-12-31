package kr.tave.minicore.claim.repository;

// 새 파일 (#72): 서류 PDF 내용 저장소 (PK = document_id).

import kr.tave.minicore.claim.domain.ClaimDocumentContent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimDocumentContentRepository extends JpaRepository<ClaimDocumentContent, Long> {
}
