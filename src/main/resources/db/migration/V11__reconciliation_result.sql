-- V11: 장부 검사(대사) 결과 저장. 하루 업무 자동 검사와 직원 수동 검사를 모두 남긴다.
-- 검사 실패로 하루 업무가 롤백돼도 실패 기록은 별도 트랜잭션으로 저장한다.
CREATE TABLE reconciliation_run (
    id                BIGSERIAL    PRIMARY KEY,
    through_date      DATE         NOT NULL,
    trigger_type      VARCHAR(10)  NOT NULL,
    status            VARCHAR(10)  NOT NULL,
    mismatch_count    INT          NOT NULL,
    premium_in_total  BIGINT       NOT NULL,
    claim_out_total   BIGINT       NOT NULL,
    executed_by       BIGINT,
    executed_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ck_reconciliation_run_trigger CHECK (trigger_type IN ('DAILY', 'MANUAL')),
    CONSTRAINT ck_reconciliation_run_status CHECK (status IN ('BALANCED', 'MISMATCH')),
    CONSTRAINT ck_reconciliation_run_count CHECK (
        mismatch_count >= 0 AND (status = 'BALANCED') = (mismatch_count = 0)),
    CONSTRAINT ck_reconciliation_run_totals CHECK (premium_in_total >= 0 AND claim_out_total >= 0),
    CONSTRAINT ck_reconciliation_run_executor CHECK (
        (trigger_type = 'MANUAL') = (executed_by IS NOT NULL))
);

COMMENT ON TABLE reconciliation_run IS '장부 검사 1회 실행 결과. DAILY는 하루 업무 마지막 단계, MANUAL은 직원 수동 실행';
COMMENT ON COLUMN reconciliation_run.through_date IS '검사 기준일. 이 날짜까지의 납부·지급과 ledger를 비교';
COMMENT ON COLUMN reconciliation_run.premium_in_total IS '기준일까지 ledger PREMIUM_IN 합계';
COMMENT ON COLUMN reconciliation_run.claim_out_total IS '기준일까지 ledger CLAIM_OUT 합계';
COMMENT ON COLUMN reconciliation_run.executed_by IS 'MANUAL 실행 직원 users.id 값 복사. 이력 보존을 위해 FK를 두지 않음';

-- 원본·ledger가 나중에 바뀌어도 당시 비교값이 남도록 FK 대신 값을 복사한다.
CREATE TABLE reconciliation_issue (
    id                  BIGSERIAL    PRIMARY KEY,
    run_id              BIGINT       NOT NULL REFERENCES reconciliation_run(id),
    issue_type          VARCHAR(30)  NOT NULL,
    source_type         VARCHAR(20)  NOT NULL,
    source_id           BIGINT       NOT NULL,
    ledger_id           BIGINT,
    source_contract_id  BIGINT,
    ledger_contract_id  BIGINT,
    source_amount       BIGINT,
    ledger_amount       BIGINT,
    source_paid_on      DATE,
    ledger_occurred_on  DATE,
    source_status       VARCHAR(20),
    ledger_type         VARCHAR(20),

    CONSTRAINT ck_reconciliation_issue_type CHECK (issue_type IN (
        'MISSING_ENTRY', 'MISSING_SOURCE', 'CONTRACT_MISMATCH', 'AMOUNT_MISMATCH',
        'DATE_MISMATCH', 'STATUS_MISMATCH', 'TYPE_MISMATCH')),
    CONSTRAINT ck_reconciliation_issue_source CHECK (source_type IN ('PREMIUM_BILL', 'PAYOUT'))
);

CREATE INDEX ix_reconciliation_issue_run ON reconciliation_issue (run_id, id);

COMMENT ON TABLE reconciliation_issue IS '장부 검사에서 찾은 불일치. source_*는 원본 기대값, ledger_*는 실제 기록값 (누락된 쪽은 NULL)';
