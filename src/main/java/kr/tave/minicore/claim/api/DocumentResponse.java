package kr.tave.minicore.claim.api;

// 새 파일 (#72): 서류 정보 응답. 직원용은 확인한 직원·시각까지, 고객용은 확인 여부만.

import kr.tave.minicore.claim.domain.ClaimDocument;
import kr.tave.minicore.claim.domain.DocumentType;

import java.time.Instant;

public record DocumentResponse(long documentId, long claimId, DocumentType docType, String fileName,
                               long sizeBytes, long uploadedBy, Instant uploadedAt, boolean verified,
                               Long verifiedBy, Instant verifiedAt) {

    /** 직원용 (전체) */
    public static DocumentResponse from(ClaimDocument d) {
        return new DocumentResponse(d.getId(), d.getClaimId(), d.getDocType(), d.getFileName(), d.getSizeBytes(),
                d.getUploadedBy(), d.getUploadedAt(), d.isVerified(), d.getVerifiedBy(), d.getVerifiedAt());
    }

    /** 고객용: 직원 계정 id는 내보내지 않음 */
    public record Mine(long documentId, DocumentType docType, String fileName, long sizeBytes, Instant uploadedAt,
                       boolean verified) {
        public static Mine from(ClaimDocument d) {
            return new Mine(d.getId(), d.getDocType(), d.getFileName(), d.getSizeBytes(), d.getUploadedAt(),
                    d.isVerified());
        }
    }
}
