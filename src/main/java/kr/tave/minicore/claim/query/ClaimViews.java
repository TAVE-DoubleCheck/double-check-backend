package kr.tave.minicore.claim.query;

// 새 파일 (#70): 청구·지급 조회 API의 응답 모양 (읽기 전용). 엔티티를 그대로 내보내지 않고 화면에 필요한 칸만 담는다.
//   날짜 칸 이름은 기존 ClaimResponse와 같은 규칙: 일어난 날 ~On (receivedOn), 정해진 날 ~Date (accidentDate).

import kr.tave.minicore.claim.domain.ClaimCheck;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.ClaimantRelation;
import kr.tave.minicore.claim.domain.IntakeChannel;
import kr.tave.minicore.claim.domain.PayoutStatus;
import kr.tave.minicore.contract.domain.ContractStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 조회 응답 모음 */
public final class ClaimViews {

    private ClaimViews() {
    }

    /** API 2 내 청구 목록 한 줄. 거절 메모는 직원 내부 기록이라 고객에게 보내지 않음 (사유 코드만) */
    public record MyClaimItem(long claimId, long contractId, String contractNo, String productShortName,
                              ClaimType type, ClaimStatus status, LocalDate accidentDate, LocalDate receivedOn,
                              LocalDate decidedOn, String rejectReason, int documentCount) {
    }

    /** API 5 직원 청구 목록 한 줄. 피보험자·청구인·접수 경로·서류 수 포함 (v0.4 8장) */
    public record AdminClaimItem(long claimId, long contractId, String contractNo, String insuredName,
                                 String productShortName, ClaimType type, ClaimStatus status,
                                 String claimantName, ClaimantRelation claimantRelation, IntakeChannel intakeChannel,
                                 LocalDate accidentDate, LocalDate receivedOn, int documentCount) {
    }

    /** API 16 지급 목록 한 줄 */
    public record PayoutItem(long payoutId, long claimId, long contractId, String contractNo, String insuredName,
                             String claimantName, ClaimantRelation claimantRelation, long amount,
                             PayoutStatus status, LocalDate approvedOn, LocalDate paidOn) {
    }

    /** API 15 계약 찾기 한 줄. 같은 이름 구분용 생년월일, 사망 청구 진행 여부(중복 접수 미리 안내) 포함 */
    public record ContractSearchItem(long contractId, String contractNo, String insuredName,
                                     LocalDate insuredBirthDate, String productCode, String productShortName,
                                     ContractStatus status, LocalDate contractDate, long insuredAmount,
                                     String beneficiaryName, String beneficiaryRelation, boolean hasActiveDeathClaim) {
    }

    // ── API 6 청구 상세 ──

    /** 청구 상세 = 청구 + 계약 + 자동 점검 결과 + 판정 기록 + 이력 + 서류 + 지급건(사망 승인 후) */
    public record ClaimDetail(ClaimInfo claim, ContractInfo contract, LocalDate checkedOn, List<CheckResult> checks,
                              List<AssessmentItem> assessments, List<HistoryItem> history,
                              List<DocumentItem> documents, PayoutInfo payout) {
    }

    public record ClaimInfo(long claimId, ClaimType type, ClaimStatus status, LocalDate accidentDate,
                            String accidentDescription, String claimantName, ClaimantRelation claimantRelation,
                            IntakeChannel intakeChannel, LocalDate receivedOn, LocalDate decidedOn,
                            String rejectReason, String rejectMemo) {
    }

    /** 가입 시점에 고정된 계약 정보 + 사고일 당시 상태 (점검 1의 근거) */
    public record ContractInfo(long contractId, String contractNo, String insuredName, String productCode,
                               String productShortName, long versionId, long insuredAmount, long monthlyPremium,
                               int payTermYears, LocalDate contractDate, ContractStatus status,
                               ContractStatus statusOnAccidentDate, String beneficiaryName,
                               String beneficiaryRelation) {
    }

    /** 점검 1건. 실패했을 때만 message·rejectReason이 있다 */
    public record CheckResult(ClaimCheck check, boolean passed, String message, String rejectReason) {
    }

    public record AssessmentItem(long assessmentId, int disabilityRate, String basis, String reason,
                                 long assessedBy, LocalDate assessedOn) {
    }

    public record HistoryItem(ClaimStatus fromStatus, ClaimStatus toStatus, long actorId, String reason,
                              LocalDate occurredOn) {
    }

    /** 서류 정보 (PDF 내용은 없음 — 열람 API로 따로 받음) */
    public record DocumentItem(long documentId, String docType, String fileName, long sizeBytes, long uploadedBy,
                               Instant uploadedAt, boolean verified, Long verifiedBy, Instant verifiedAt) {
    }

    public record PayoutInfo(long payoutId, long amount, PayoutStatus status, LocalDate approvedOn, LocalDate paidOn) {
    }
}
