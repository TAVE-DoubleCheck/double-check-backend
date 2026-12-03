package kr.tave.minicore.ledger;

/** 장부 검사 실행 경로. DAILY = 하루 업무 마지막 단계, MANUAL = 직원 수동 실행 */
public enum ReconciliationTrigger {
    DAILY,
    MANUAL
}
