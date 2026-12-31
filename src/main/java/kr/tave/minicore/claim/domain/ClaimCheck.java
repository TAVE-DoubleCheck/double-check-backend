package kr.tave.minicore.claim.domain;

// 새 파일 (#33): 청구 자동 점검 6가지의 이름표 (노션 API 명세 「자동 점검 6가지」의 check 이름 그대로).
//   실패하면 거절 사유 코드(V5 ck_claim_reject_reason)와 1:1로 이어진다 → 심사 이슈에서 거절 사유 자동 채움에 쓴다.
// 변경 (#70): appliesTo 추가 — 청구 상세 화면에서 종류별 대상 점검만 보여 주기 위함 (노션 명세 「대상」 칸).
// 변경 (#40): eventCode 추가 — 실패한 점검의 근거 약관 조항 이름표 (policy_clause.event_code).

/** 자동 점검 항목 */
public enum ClaimCheck {
    COVERED_ON_ACCIDENT_DATE("NOT_COVERED", "사고일에 보장 중인 계약이 아닙니다"),          // 1. 사고일 당시 상태가 보장 중
    AFTER_CONTRACT_START("BEFORE_CONTRACT", "계약 성립(첫 보험료 납부) 전에 난 사고입니다"),  // 2. 계약일 이후 사고
    WITHIN_PAY_TERM("AFTER_PAY_TERM", "보험료 납입기간이 끝난 뒤 난 장해입니다"),           // 3. 납입기간 중 장해 (납입면제 대상)
    DISABILITY_RATE_50("DISABILITY_RATE_UNDER_50", "장해지급률이 50% 미만입니다"),        // 4. 심사 때만
    BENEFICIARY_MATCH("BENEFICIARY_MISMATCH", "청구인이 계약 수익자와 다릅니다"),           // 5. 심사 때만
    NOT_DUPLICATE("DUPLICATE", "진행 중이거나 승인된 같은 종류의 청구가 있습니다");         // 6. 거절된 건은 제외

    private final String rejectReason; // 실패 시 거절 사유 코드
    private final String message;      // 실패 시 안내 문장 (개발자용, 화면 문구는 FE)

    ClaimCheck(String rejectReason, String message) {
        this.rejectReason = rejectReason;
        this.message = message;
    }

    /** 이 점검이 실패했을 때 쓰는 거절 사유 코드 (claim.reject_reason) */
    public String rejectReason() {
        return rejectReason;
    }

    /** 실패 안내 문장 */
    public String message() {
        return message;
    }

    /**
     * #40: 이 점검이 실패했을 때의 근거 이름표. 근거 조항이 시드에 없으면 null (점검 5 수익자·6 중복).
     * default 없는 switch → 점검을 새로 추가하면 여기서 컴파일 오류가 나서 이름표를 정하게 된다.
     */
    public ClaimEventCode eventCode() {
        return switch (this) {
            case COVERED_ON_ACCIDENT_DATE -> ClaimEventCode.CONTRACT_LAPSED;     // 제28조①
            case AFTER_CONTRACT_START -> ClaimEventCode.CONTRACT_ACTIVATED;      // 제25조①
            case WITHIN_PAY_TERM, DISABILITY_RATE_50 -> ClaimEventCode.PREMIUM_WAIVED; // 둘 다 제4조①
            case BENEFICIARY_MATCH, NOT_DUPLICATE -> null;
        };
    }

    /** #70: 이 점검이 해당 청구 종류의 대상인가. 3·4 = 장해만, 5 = 사망만, 나머지는 둘 다 (checkIntake·checkApproval과 같은 조건) */
    public boolean appliesTo(ClaimType type) {
        return switch (this) {
            case WITHIN_PAY_TERM, DISABILITY_RATE_50 -> type == ClaimType.DISABILITY;
            case BENEFICIARY_MATCH -> type == ClaimType.DEATH;
            default -> true;
        };
    }
}
