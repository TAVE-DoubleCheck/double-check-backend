package kr.tave.minicore.claim.api;

// 새 파일 (#33): 청구 응답. 날짜 칸 이름은 계약 API(BE B, appliedOn·contractDate)와 같은 규칙:
//   일어난 날 ~On (receivedOn), 정해진 날 ~Date (accidentDate).
// 변경 (#40): eventCodes 추가 — 접수 응답은 [CLAIM_SUBMITTED], 그 외(심사 시작)는 빈 목록.

import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.ClaimEventCode;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.ClaimantRelation;
import kr.tave.minicore.claim.domain.IntakeChannel;

import java.time.LocalDate;
import java.util.List;

public record ClaimResponse(
        long claimId,
        long contractId,
        ClaimType type,
        ClaimStatus status,
        LocalDate accidentDate,
        String claimantName,
        ClaimantRelation claimantRelation,
        IntakeChannel intakeChannel,
        LocalDate receivedOn,
        List<String> eventCodes) { // 근거 약관 조항 이름표 (policy_clause.event_code)

    /** 엔티티 → 응답 (이름표 없음) */
    public static ClaimResponse from(Claim c) {
        return of(c, List.of());
    }

    /** #40: 접수 응답 = 청구 접수 이름표 */
    public static ClaimResponse received(Claim c) {
        return of(c, ClaimEventCode.names(List.of(ClaimEventCode.CLAIM_SUBMITTED)));
    }

    private static ClaimResponse of(Claim c, List<String> eventCodes) {
        return new ClaimResponse(c.getId(), c.getContractId(), c.getType(), c.getStatus(), c.getAccidentDate(),
                c.getClaimantName(), c.getClaimantRelation(), c.getIntakeChannel(), c.getReceivedOn(), eventCodes);
    }
}
