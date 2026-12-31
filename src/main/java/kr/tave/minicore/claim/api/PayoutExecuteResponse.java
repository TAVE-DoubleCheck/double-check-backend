package kr.tave.minicore.claim.api;

// 새 파일 (#38): 지급 실행 응답 (노션 명세 「지급 실행」 [확정] 4칸 + claimId·contractStatus).
// 변경 (#40): eventCodes = [DEATH_PAID, CONTRACT_TERMINATED_BY_DEATH] (돈 지급 / 계약 종료 근거를 각각).

import kr.tave.minicore.claim.service.PayoutService.PayoutResult;
import kr.tave.minicore.claim.domain.ClaimEventCode;
import kr.tave.minicore.contract.domain.ContractStatus;

import java.time.LocalDate;
import java.util.List;

public record PayoutExecuteResponse(
        long payoutId,
        long claimId,
        long amount,                  // 지급액 = 가입금액 (단순화)
        LocalDate paidOn,             // 업무 날짜
        long ledgerEntryId,           // 장부 출금 줄 id
        ContractStatus contractStatus,   // TERMINATED
        List<String> eventCodes) {       // 근거 약관 조항 이름표 (별표1 + 제24조)

    /** 결과 → 응답 */
    public static PayoutExecuteResponse from(PayoutResult r) {
        return new PayoutExecuteResponse(r.payout().getId(), r.payout().getClaimId(), r.payout().getAmount(),
                r.payout().getPaidOn(), r.ledgerEntry().getId(), r.contract().getStatus(),
                ClaimEventCode.names(List.of(ClaimEventCode.DEATH_PAID, ClaimEventCode.CONTRACT_TERMINATED_BY_DEATH)));
    }
}
