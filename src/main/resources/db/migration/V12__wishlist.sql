-- =====================================================================
-- V12 (BE B): 찜 (API v0.5 N8~N10)
--   로그인 고객이 상품을 찜. 같은 사람·같은 상품은 1행 (두 번 눌러도, 동시에 눌러도)
--   상품 하트 표시는 상품 API에 넣지 않고 FE가 찜 목록을 따로 받아 합친다 (v0.5 3장)
-- =====================================================================
CREATE TABLE wishlist (
    id            BIGSERIAL    PRIMARY KEY,
    user_id       BIGINT       NOT NULL REFERENCES users (id),
    product_code  VARCHAR(10)  NOT NULL REFERENCES product (product_code),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_wishlist_user_product UNIQUE (user_id, product_code)
);

COMMENT ON TABLE wishlist IS '찜. (user_id, product_code) 유일 → PUT 찜 추가는 여러 번 불러도 1행';
