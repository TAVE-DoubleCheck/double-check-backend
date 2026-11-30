-- =====================================================================
-- V10 (초안 — 번호는 PR 전에 팀 채널에서 선점): 상품군 · 가입금액 한도
--   근거: API_추가목록_v0.5 C1(product.category), N3(비교: AMOUNT_OUT_OF_RANGE)
--   데이터는 seed/reference_seed.sql (product FK가 있어 product_seed 복원 뒤)
--   기존 테이블 구조는 바꾸지 않음 (컬럼 1개 추가 + 새 테이블 1개)
-- =====================================================================

-- 1) 상품군. 값 목록은 v0.5 문서 기준. 상품군이 늘면 CHECK를 새 마이그레이션으로 넓힌다
--    NULL 허용: 적재 직후(분류 전) 상태를 허용. 목록 API는 category가 있는 상품만 노출하도록 할 것
ALTER TABLE product ADD COLUMN category VARCHAR(20);
ALTER TABLE product ADD CONSTRAINT ck_product_category
    CHECK (category IS NULL OR category IN ('WHOLE_LIFE', 'DISEASE'));
COMMENT ON COLUMN product.category IS '상품군. API에 없는 값이라 시드에서 채움 (WHOLE_LIFE / DISEASE)';

-- 2) 주계약 가입금액 한도 (사업방법서 "보험가입금액의 한도")
--    공공 API에 없는 값 → 사업방법서를 보고 넣고, 출처(문서·항)를 반드시 남긴다
--    한도가 없는 상품(행 0개)은 기존 규칙(quote 설정의 공통 한도)을 그대로 쓴다
CREATE TABLE sum_insured_limit (
    product_code    VARCHAR(10)  NOT NULL REFERENCES product (product_code),
    age_from        SMALLINT     NOT NULL,           -- 보험나이, 포함
    age_to          SMALLINT     NOT NULL,           -- 보험나이, 포함
    min_won         BIGINT       NOT NULL,
    max_won         BIGINT       NOT NULL,
    unit_won        BIGINT       NOT NULL,           -- 가입 단위 (예: 500만원 단위)
    source_doc      VARCHAR(60)  NOT NULL,
    source_section  VARCHAR(30)  NOT NULL,
    CONSTRAINT pk_sum_insured_limit PRIMARY KEY (product_code, age_from),
    CONSTRAINT ck_sil_age    CHECK (age_from >= 0 AND age_from <= age_to),
    CONSTRAINT ck_sil_amount CHECK (min_won > 0 AND min_won <= max_won AND unit_won > 0),
    CONSTRAINT ck_sil_unit   CHECK ((max_won - min_won) % unit_won = 0),
    -- 같은 상품의 나이 구간이 겹치면 거부 → 나이 하나에 한도는 최대 1개 (product_version 기간 겹침 방지와 같은 방식)
    CONSTRAINT ex_sil_no_overlap EXCLUDE USING gist (
        product_code WITH =,
        int4range(age_from, age_to, '[]') WITH &&
    )
);
COMMENT ON TABLE sum_insured_limit IS '사업방법서의 주계약 가입금액 한도 (나이 구간별). 수작업 입력, 출처 필수';
