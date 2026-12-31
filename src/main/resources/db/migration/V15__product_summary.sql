-- =====================================================================
-- V15 (번호는 PR 전에 팀 채널에서 선점): 약관 요약 (API v0.5 N1)
--   데이터는 seed/summary_seed.sql (선행: product_seed → reference_seed, policy_clause FK)
--
-- 원칙
--   * 서버는 LLM을 부르지 않는다. 요약은 미리 써 두고 사람이 검수한 데이터이고, 서버는 읽기만 한다.
--   * 화면에 나가는 것은 status = 'REVIEWED' 뿐이다. 초안(DRAFT)은 DB에 있어도 조회되지 않는다.
--   * 요약은 상품이 아니라 상품 "버전"에 붙는다 (가입 시점 버전 고정과 같은 원칙).
--     약관이 바뀌어 새 버전이 생기면 요약도 새로 쓰고 다시 검수해야 한다.
-- =====================================================================

CREATE TABLE product_summary (
    id           BIGSERIAL    PRIMARY KEY,
    version_id   BIGINT       NOT NULL REFERENCES product_version (id),
    status       VARCHAR(10)  NOT NULL DEFAULT 'DRAFT',
    one_line     TEXT         NOT NULL,                -- 한 줄 요약
    drafted_by   VARCHAR(60)  NOT NULL,                -- 초안을 누가(무엇이) 썼는지. 예: 'AI 초안'
    reviewed_by  VARCHAR(100),                         -- 검수자 (2인: 지민 + DA)
    reviewed_at  DATE,                                 -- 검수일 (업무 날짜)
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_product_summary_status CHECK (status IN ('DRAFT', 'REVIEWED', 'REJECTED')),
    -- 검수자·검수일 없이는 REVIEWED가 될 수 없다. 반대로 초안에 검수 기록이 남아 있을 수도 없다
    CONSTRAINT ck_product_summary_review CHECK (
        (status = 'DRAFT' AND reviewed_by IS NULL AND reviewed_at IS NULL)
        OR (status <> 'DRAFT' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);

-- 한 버전에 화면으로 나가는 요약은 최대 1개 (초안·반려본은 여러 개 있어도 된다)
CREATE UNIQUE INDEX ux_product_summary_reviewed ON product_summary (version_id) WHERE status = 'REVIEWED';
CREATE INDEX ix_product_summary_version ON product_summary (version_id);

CREATE TABLE product_summary_section (
    id            BIGSERIAL    PRIMARY KEY,
    summary_id    BIGINT       NOT NULL REFERENCES product_summary (id) ON DELETE CASCADE,
    sort_order    SMALLINT     NOT NULL,
    section_type  VARCHAR(20)  NOT NULL,
    title         VARCHAR(60)  NOT NULL,
    items         TEXT[]       NOT NULL,               -- 화면에 순서대로 보여 줄 문장
    CONSTRAINT uq_product_summary_section_order UNIQUE (summary_id, sort_order),
    CONSTRAINT uq_product_summary_section_type UNIQUE (summary_id, section_type),
    CONSTRAINT ck_product_summary_section_type CHECK (
        section_type IN ('COVERAGE', 'ELIGIBILITY', 'PREMIUM_EXAMPLE', 'SURRENDER_TYPE', 'CAUTION')),
    CONSTRAINT ck_product_summary_section_items CHECK (cardinality(items) > 0)
);

-- 섹션의 근거 조항. 없는 조항 번호를 요약에 적을 수 없도록 policy_clause를 FK로 가리킨다
CREATE TABLE product_summary_section_clause (
    section_id  BIGINT       NOT NULL REFERENCES product_summary_section (id) ON DELETE CASCADE,
    clause_key  VARCHAR(30)  NOT NULL REFERENCES policy_clause (clause_key),
    sort_order  SMALLINT     NOT NULL,
    CONSTRAINT pk_product_summary_section_clause PRIMARY KEY (section_id, clause_key)
);

COMMENT ON TABLE product_summary IS '상품 버전별 약관 요약. REVIEWED만 API(N1)로 노출';
COMMENT ON COLUMN product_summary_section.section_type IS '한 줄 요약(ONE_LINE)은 섹션이 아니라 product_summary.one_line에 둔다';
