-- =====================================================================
-- V16 (번호는 PR 전에 팀 채널에서 선점): 적재 실행 1회 기록
--   ingest_log는 API별 기록(약관·보험료·보장 = 1회에 3행)이라 "한 번의 적재"를 묶을 곳이 없었다.
--
-- 원칙
--   * 적재는 한 번에 하나만 돈다. 앱 코드가 아니라 DB 부분 유니크 인덱스가 막는다.
--     (버튼을 두 번 누르거나 직원 두 명이 동시에 눌러도 늦은 쪽은 INSERT에서 실패 → 409)
--   * started_at / finished_at 은 기술용 시각(DB now()). 업무 날짜는 business_date 에 따로 둔다.
-- =====================================================================

CREATE TABLE ingest_run (
    id             BIGSERIAL    PRIMARY KEY,
    trigger_type   VARCHAR(10)  NOT NULL,              -- STARTUP(서버 기동) / MANUAL(직원 실행)
    requested_by   BIGINT,                             -- MANUAL일 때 직원 회원 id
    business_date  DATE         NOT NULL,              -- 실행 당시 업무 날짜 (유효 버전 판단 기준)
    status         VARCHAR(10)  NOT NULL DEFAULT 'RUNNING',
    started_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at    TIMESTAMPTZ,
    message        TEXT,                               -- 성공 = 적재 리포트, 실패 = 원인

    CONSTRAINT ck_ingest_run_trigger CHECK (trigger_type IN ('STARTUP', 'MANUAL')),
    CONSTRAINT ck_ingest_run_staff   CHECK ((trigger_type = 'MANUAL') = (requested_by IS NOT NULL)),
    CONSTRAINT ck_ingest_run_status  CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED')),
    CONSTRAINT ck_ingest_run_finish  CHECK ((status = 'RUNNING') = (finished_at IS NULL))
);

-- 실행 중인 적재는 최대 1건
CREATE UNIQUE INDEX ux_ingest_run_running ON ingest_run (status) WHERE status = 'RUNNING';

-- 이 마이그레이션 이전 기록은 NULL로 남는다 (어느 실행에 속했는지 확실히 알 수 없어 추측해서 채우지 않는다)
ALTER TABLE ingest_log ADD COLUMN ingest_run_id BIGINT REFERENCES ingest_run (id);
CREATE INDEX ix_ingest_log_run ON ingest_log (ingest_run_id);
