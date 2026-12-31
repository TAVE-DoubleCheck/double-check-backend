package kr.tave.minicore.claim.domain;

// 새 파일 (#72): 청구 서류 정보 1건 (V5 claim_document). PDF 내용은 ClaimDocumentContent(다른 테이블)에 따로 둔다
//   → 서류 목록·상세를 읽을 때 최대 10MB짜리 내용을 함께 읽지 않는다.
//   종류별 1개(uq_claim_document).
// 변경 (#75): 같은 종류 재업로드 = 이 행을 교체하고 확인함 해제 (replaceFile).

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 청구 서류 */
@Entity
@Table(name = "claim_document")
public class ClaimDocument {

    /** 서류 1개 최대 크기 10MB (v0.4 7장, DB ck_claim_document_size) */
    public static final long MAX_SIZE_BYTES = 10L * 1024 * 1024;
    public static final String PDF = "application/pdf";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "claim_id", nullable = false, updatable = false)
    private Long claimId;

    @Enumerated(EnumType.STRING)
    @Column(name = "doc_type", nullable = false, updatable = false)
    private DocumentType docType;

    @Column(name = "file_name", nullable = false)
    private String fileName; // 올린 파일 원래 이름 (화면 표시용)

    @Column(name = "content_type", nullable = false)
    private String contentType; // 지금은 PDF만 (DB ck_claim_document_pdf)

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "uploaded_by", nullable = false)
    private Long uploadedBy; // 고객 또는 대리 업로드 직원

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    @Column(name = "is_verified", nullable = false)
    private boolean verified; // 심사자 「확인함」 (진위 확인을 대신함, 단순화)

    @Column(name = "verified_by")
    private Long verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    protected ClaimDocument() {
    }

    /** 새 서류 (확인 전 상태로 시작). 파일 검증은 호출하는 쪽(업로드 서비스)에서 끝낸 뒤 부른다 */
    public static ClaimDocument create(long claimId, DocumentType docType, String fileName, long sizeBytes,
                                       long uploadedBy, Instant now) {
        ClaimDocument d = new ClaimDocument();
        d.claimId = claimId;
        d.docType = docType;
        d.fileName = fileName;
        d.contentType = PDF;
        d.sizeBytes = sizeBytes;
        d.uploadedBy = uploadedBy;
        d.uploadedAt = now;
        return d;
    }

    /** 같은 종류 재업로드: 파일 정보를 바꾸고 확인함은 해제 (새 파일은 아직 아무도 확인하지 않음) */
    public void replaceFile(String fileName, long sizeBytes, long uploadedBy, Instant now) {
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = now;
        changeVerification(false, uploadedBy, now); // 확인한 직원·시각도 함께 지움
    }

    /** 심사자 확인 체크·해제. 누가·언제는 로그인 계정과 서버 시각으로만 기록 (요청 본문으로 받지 않음) */
    public void changeVerification(boolean verified, long staffId, Instant now) {
        this.verified = verified;
        this.verifiedBy = verified ? staffId : null; // DB ck_claim_document_verified: 확인함 ⇔ 누가·언제 있음
        this.verifiedAt = verified ? now : null;
    }

    public Long getId() {
        return id;
    }

    public Long getClaimId() {
        return claimId;
    }

    public DocumentType getDocType() {
        return docType;
    }

    public String getFileName() {
        return fileName;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public Long getUploadedBy() {
        return uploadedBy;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public boolean isVerified() {
        return verified;
    }

    public Long getVerifiedBy() {
        return verifiedBy;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }
}
