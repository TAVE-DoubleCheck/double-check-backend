package kr.tave.minicore.claim.domain;

// 새 파일 (#72): 청구 서류 종류 (V5 ck_claim_document_type 값 그대로).
//   고객 장해: 청구서·장해진단서·신분증 (v0.4 7장) / 직원 대리 사망: 청구서·사망진단서·청구인 신분증 (정리 v2 7.3)

/** 청구 서류 종류 */
public enum DocumentType {
    CLAIM_FORM,        // 청구서 (공통)
    DIAGNOSIS,         // 장해진단서 (장해만)
    DEATH_CERTIFICATE, // 사망진단서 (사망만)
    ID_CARD;           // 신분증 (장해 = 본인, 사망 = 청구인)

    /** 이 청구 종류에 낼 수 있는 서류인가 */
    public boolean allowedFor(ClaimType type) {
        return switch (this) {
            case DIAGNOSIS -> type == ClaimType.DISABILITY;
            case DEATH_CERTIFICATE -> type == ClaimType.DEATH;
            default -> true;
        };
    }
}
