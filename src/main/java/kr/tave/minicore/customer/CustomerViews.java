package kr.tave.minicore.customer;

import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.PayoutStatus;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.contract.domain.ContractStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 직원용 고객 관리 응답 모음 (화면 ⑨, 읽기 전용). 비밀번호 해시는 SQL에서부터 읽지 않는다 */
public final class CustomerViews {

    private CustomerViews() {
    }

    /**
     * 고객 목록 한 줄.
     *
     * @param birthDate         같은 이름 구분용
     * @param joinedAt          회원가입 시각 (실제 시각. 업무 날짜 아님)
     * @param contractsByStatus 계약 상태별 건수. 0건인 상태는 빠진다
     * @param openClaimCount    아직 끝나지 않은 청구 수 (접수·심사 중·승인)
     */
    public record CustomerItem(long customerId, String name, String email, LocalDate birthDate, Instant joinedAt,
                               boolean emailOptIn, long contractCount, Map<ContractStatus, Long> contractsByStatus,
                               long openClaimCount) {
    }

    /** 고객 상세 = 기본 정보 + 계약 전체 + 청구 전체 (모두 최신순) */
    public record CustomerDetail(CustomerInfo customer, List<ContractItem> contracts, List<ClaimItem> claims) {
    }

    public record CustomerInfo(long customerId, String name, String email, LocalDate birthDate, String sex,
                               Instant joinedAt, boolean emailOptIn) {
    }

    /**
     * 가입 시점에 고정된 계약 값 + 납입 현황.
     *
     * @param overdueInstallments 미납(OVERDUE) 청구서 수
     */
    public record ContractItem(long contractId, String contractNo, String productCode, String productName,
                               ContractStatus status, long insuredAmount, long monthlyPremium, LocalDate appliedOn,
                               LocalDate contractDate, boolean autoDebit, long paidInstallments,
                               int totalInstallments, long overdueInstallments) {
    }

    /** 청구 한 건. 지급건은 사망 청구가 승인된 뒤에만 있어 그 전에는 payout* 가 null */
    public record ClaimItem(long claimId, long contractId, String contractNo, ClaimType type, ClaimStatus status,
                            LocalDate accidentDate, LocalDate receivedOn, LocalDate decidedOn,
                            Long payoutAmount, PayoutStatus payoutStatus, LocalDate paidOn) {
    }

    /**
     * 고객 장부.
     *
     * @param throughDate 기준 업무 날짜. 이 날짜까지의 기록만 센다
     * @param matched     모든 계약의 장부 합이 납부·지급 원본 합과 같은가
     * @param contracts   계약별 대사. 돈이 오가지 않은 계약도 0원으로 나온다
     * @param entries     장부 기록 (최신순, 페이지)
     */
    public record CustomerLedger(long customerId, LocalDate throughDate, long premiumInTotal, long claimOutTotal,
                                 boolean matched, List<ContractBalance> contracts, PageResponse<LedgerItem> entries) {
    }

    /**
     * 계약별 대사 (대사 = 두 기록이 맞는지 맞춰 보는 것). 왼쪽이 원본, 오른쪽이 장부.
     *
     * @param paidBillTotal   납부 완료 청구서 합 ↔ premiumInTotal 장부 입금 합
     * @param paidPayoutTotal 지급 완료 보험금 합 ↔ claimOutTotal 장부 출금 합
     */
    public record ContractBalance(long contractId, String contractNo, long paidBillTotal, long premiumInTotal,
                                  long paidPayoutTotal, long claimOutTotal) {

        public boolean isMatched() {
            return paidBillTotal == premiumInTotal && paidPayoutTotal == claimOutTotal;
        }
    }

    /**
     * 장부 한 줄.
     *
     * @param type          PREMIUM_IN(보험료 입금) / CLAIM_OUT(보험금 출금)
     * @param installmentNo 입금이면 납입 회차, 출금이면 null
     * @param claimId       출금이면 근거 청구, 입금이면 null
     */
    public record LedgerItem(long ledgerId, long contractId, String contractNo, String type, long amount,
                             LocalDate occurredOn, Integer installmentNo, Long claimId) {
    }
}
