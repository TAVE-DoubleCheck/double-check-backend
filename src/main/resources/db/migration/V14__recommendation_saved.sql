-- =====================================================================
-- V14 (BE B): 저장한 추천 (API v0.5 N5~N7)
--   추천 계산(N4)은 저장하지 않는다. 로그인 고객이 "결과 저장"을 누르면 서버가 다시 계산해서 여기 남긴다.
--   건강 정보 컬럼은 두지 않는다 (민감정보, 추천규칙 v0 2장). 건강 정보가 들어온 저장 요청은 API가 400으로 거절.
--   입력 조건 + 적용 규칙 버전을 같이 남겨 "그때 어떤 조건·규칙으로 추천받았는지" 다시 볼 수 있게 한다.
--   V13은 하루 처리 이력(경진)이 사용.
-- =====================================================================
CREATE TABLE recommendation_result (
    id            BIGSERIAL    PRIMARY KEY,
    user_id       BIGINT       NOT NULL REFERENCES users (id),
    birth_date    DATE         NOT NULL,
    sex           CHAR(1)      NOT NULL,
    budget_won    BIGINT       NOT NULL,
    purpose       VARCHAR(10)  NOT NULL,
    keep_plan     VARCHAR(12)  NOT NULL,
    rule_version  VARCHAR(20)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_recommendation_sex CHECK (sex IN ('M', 'W')),
    CONSTRAINT ck_recommendation_budget CHECK (budget_won > 0),
    CONSTRAINT ck_recommendation_purpose CHECK (purpose IN ('DEATH', 'DIABETES', 'UNKNOWN')),
    CONSTRAINT ck_recommendation_keep_plan CHECK (keep_plan IN ('KEEP_TO_END', 'MAY_CANCEL', 'UNKNOWN'))
);

CREATE INDEX ix_recommendation_result_user ON recommendation_result (user_id, id DESC);

CREATE TABLE recommendation_item (
    id               BIGSERIAL     PRIMARY KEY,
    result_id        BIGINT        NOT NULL REFERENCES recommendation_result (id) ON DELETE CASCADE,
    rank_no          SMALLINT      NOT NULL,
    product_code     VARCHAR(10)   NOT NULL REFERENCES product (product_code),
    monthly_premium  BIGINT,
    -- 이유 코드: 쉼표로 이은 대문자 코드 (예: PURPOSE_DEATH,TYPE_50_KEEP_TO_END)
    reason_codes     VARCHAR(500)  NOT NULL,
    -- 저장 당시 템플릿 문장 (줄바꿈으로 구분). 규칙이 바뀌어도 그때 보여 준 문장을 그대로 다시 보여 주기 위해
    reason_texts     TEXT,
    CONSTRAINT uq_recommendation_item_rank UNIQUE (result_id, rank_no),
    CONSTRAINT ck_recommendation_item_rank CHECK (rank_no >= 1),
    CONSTRAINT ck_recommendation_item_premium CHECK (monthly_premium IS NULL OR monthly_premium >= 0)
);

COMMENT ON TABLE recommendation_result IS '저장한 추천. 건강 정보 컬럼 없음. 같은 조건으로 두 번 저장하면 2건 (이력)';
