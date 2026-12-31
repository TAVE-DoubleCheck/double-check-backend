package kr.tave.minicore.claim.service;

// 새 파일 (#72): 청구 서류 조회·열람·확인 체크. 업로드(API 3·12)는 다음 이슈에서 이 서비스에 추가.
//   권한 규칙: 고객은 내 계약의 청구만(아니면 404, 존재를 숨김), 서류는 경로의 청구에 속한 것만(아니면 404).

import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.ClaimDocument;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.repository.ClaimDocumentContentRepository;
import kr.tave.minicore.claim.repository.ClaimDocumentRepository;
import kr.tave.minicore.claim.repository.ClaimRepository;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.contract.repository.ContractRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 청구 서류 */
@Service
public class ClaimDocumentService {

    /** 서류를 올리거나 확인 체크를 바꿀 수 있는 청구 상태: 승인·거절로 결정되면 서류도 고정 */
    static final Set<ClaimStatus> DOCUMENT_EDITABLE = Set.of(ClaimStatus.RECEIVED, ClaimStatus.REVIEWING);

    private final ClaimRepository claims;
    private final ClaimDocumentRepository documents;
    private final ClaimDocumentContentRepository contents;
    private final ContractRepository contracts;
    private final Clock systemClock; // 확인 시각 = 실제 시각(*_at). 업무 날짜(ClockService)와 다름

    public ClaimDocumentService(ClaimRepository claims, ClaimDocumentRepository documents,
                                ClaimDocumentContentRepository contents, ContractRepository contracts) {
        this.claims = claims;
        this.documents = documents;
        this.contents = contents;
        this.contracts = contracts;
        this.systemClock = Clock.systemUTC();
    }

    /** PDF 열람 결과 */
    public record PdfFile(String fileName, byte[] content) {
    }

    /** API 4: 내 청구의 서류 목록 (고객) */
    @Transactional(readOnly = true)
    public List<ClaimDocument> listMine(long userId, long claimId) {
        Claim claim = loadMine(userId, claimId);
        return documents.findByClaimIdOrderByDocTypeAsc(claim.getId());
    }

    /** API 13: 서류 PDF 내용 (직원) */
    @Transactional(readOnly = true)
    public PdfFile pdf(long claimId, long documentId) {
        ClaimDocument doc = loadDocument(claimId, documentId);
        byte[] content = contents.findById(doc.getId())
                .orElseThrow(() -> new IllegalStateException("서류 내용 없음: " + doc.getId())) // 정보만 있고 내용이 없으면 서버 버그 → 500
                .getContent();
        return new PdfFile(doc.getFileName(), content);
    }

    /** API 14: 심사자 확인 체크·해제 (직원). 결정된 청구(승인·거절·지급·완료)는 409 */
    @Transactional
    public ClaimDocument changeVerification(long claimId, long documentId, boolean verified, long staffId) {
        Claim claim = load(claimId);
        requireEditable(claim, "서류 확인 체크");
        ClaimDocument doc = loadDocument(claimId, documentId);
        doc.changeVerification(verified, staffId, Instant.now(systemClock));
        return doc;
    }

    // ── 공통 ──

    /** 청구가 아직 결정 전(접수·심사 중)인지 확인 */
    static void requireEditable(Claim claim, String action) {
        if (!DOCUMENT_EDITABLE.contains(claim.getStatus())) {
            throw new ApiException(ErrorCode.INVALID_CLAIM_STATUS,
                    action + "은(는) 접수·심사 중인 청구만 가능합니다. 현재: " + claim.getStatus());
        }
    }

    /** 고객 본인 계약의 청구만. 남의 청구도 "없음"과 같은 404 */
    Claim loadMine(long userId, long claimId) {
        Claim claim = load(claimId);
        boolean mine = contracts.findById(claim.getContractId())
                .map(c -> Objects.equals(c.getUserId(), userId))
                .orElse(false);
        if (!mine) {
            throw new ApiException(ErrorCode.CLAIM_NOT_FOUND, "청구 없음: " + claimId);
        }
        return claim;
    }

    Claim load(long claimId) {
        return claims.findById(claimId)
                .orElseThrow(() -> new ApiException(ErrorCode.CLAIM_NOT_FOUND, "청구 없음: " + claimId));
    }

    /** 경로의 청구에 속한 서류만. 다른 청구의 서류 id면 404 */
    private ClaimDocument loadDocument(long claimId, long documentId) {
        load(claimId); // 청구가 없으면 CLAIM_NOT_FOUND
        return documents.findByIdAndClaimId(documentId, claimId)
                .orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_NOT_FOUND,
                        "서류 없음: 청구 " + claimId + " / 서류 " + documentId));
    }
}
