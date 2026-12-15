-- 초안 번호 V13: 팀에서 번호를 배정하면 최초 배포 전에 맞춘다. 적용 후에는 수정하지 않는다.
CREATE TABLE daily_work_run (
    id BIGSERIAL PRIMARY KEY,
    business_date DATE NOT NULL,
    status VARCHAR(10) NOT NULL CHECK (status IN ('SUCCEEDED', 'FAILED')),
    failed_stage VARCHAR(20),
    error_code VARCHAR(60),
    reconciliation_run_id BIGINT,
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT ck_daily_work_failure CHECK (
        (status = 'SUCCEEDED' AND failed_stage IS NULL AND error_code IS NULL)
        OR (status = 'FAILED' AND failed_stage IS NOT NULL AND error_code IS NOT NULL))
);
CREATE UNIQUE INDEX uq_daily_work_success_date ON daily_work_run(business_date) WHERE status = 'SUCCEEDED';
CREATE INDEX ix_daily_work_date_id ON daily_work_run(business_date, id DESC);

CREATE TABLE daily_work_step (
    run_id BIGINT NOT NULL REFERENCES daily_work_run(id),
    stage VARCHAR(20) NOT NULL CHECK (stage IN ('BILLING','AUTO_DEBIT','LAPSE','MATURITY','RECONCILIATION')),
    position SMALLINT NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('SUCCEEDED','ROLLED_BACK','FAILED','SKIPPED')),
    item_count INT NOT NULL CHECK (item_count >= 0),
    PRIMARY KEY (run_id, stage)
);
CREATE TABLE daily_work_item (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL,
    stage VARCHAR(20) NOT NULL,
    operation VARCHAR(20) NOT NULL CHECK (operation IN ('BILL_ISSUE','AUTO_DEBIT','OVERDUE','LAPSE','VOID','MATURITY')),
    contract_id BIGINT NOT NULL,
    customer_id BIGINT NOT NULL,
    bill_id BIGINT,
    ledger_id BIGINT,
    amount BIGINT CHECK (amount > 0),
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL,
    FOREIGN KEY (run_id, stage) REFERENCES daily_work_step(run_id, stage)
);
CREATE INDEX ix_daily_work_item_run_operation ON daily_work_item(run_id, operation, id);
COMMENT ON TABLE daily_work_run IS '하루 처리 시도. 성공은 당일 업무와 커밋, 실패는 별도 커밋. 시작 중인 시도는 포함하지 않음';
COMMENT ON TABLE daily_work_item IS '원본 FK 없이 식별자와 값을 복사. FAILED 실행의 항목은 전부 롤백된 시도임';
COMMENT ON COLUMN daily_work_run.reconciliation_run_id IS '장부 검사 기록 id 복사. 하루 처리 run_id와 구분';
