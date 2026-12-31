package kr.tave.minicore.claim.domain;

// 새 파일 (#72): 서류 PDF 내용 (V5 claim_document_content, BYTEA). 서류 정보와 1:1, PK = document_id.
//   DB 저장은 안건 C-7 잠정 결정: Render 무료 플랜은 서버 파일이 재배포·재시작 때 사라진다.

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 서류 PDF 내용 */
@Entity
@Table(name = "claim_document_content")
public class ClaimDocumentContent {

    @Id
    @Column(name = "document_id")
    private Long documentId;

    @Column(name = "content", nullable = false)
    private byte[] content; // PostgreSQL BYTEA

    protected ClaimDocumentContent() {
    }

    public ClaimDocumentContent(long documentId, byte[] content) {
        this.documentId = documentId;
        this.content = content;
    }

    /** 내용 교체 (같은 종류 재업로드) */
    public void replace(byte[] content) {
        this.content = content;
    }

    public Long getDocumentId() {
        return documentId;
    }

    public byte[] getContent() {
        return content;
    }
}
