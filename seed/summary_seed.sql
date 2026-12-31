-- =====================================================================
-- summary_seed: 약관 요약 (API v0.5 N1, 테이블은 V15)
--   순서: Flyway → seed/product_seed.sql → seed/reference_seed.sql → 이 파일 (policy_clause FK)
--   다시 실행해도 된다: 아래 4개 상품의 요약을 지우고 새로 넣는다
--
-- 지금 상태: 4건 모두 DRAFT (AI가 쓴 초안, 검수 전)
--   DRAFT는 API로 나가지 않는다. GET /api/products/{code}/summary 는 404, 상세의 summaryAvailable 은 false.
--
-- 근거 문서 (검수할 때 이 문서와 대조)
--   약관        EPOST_TERMSP400084.pdf (8종 공통)  → 보장 내용, 해약환급금 유형, 주의할 점
--   사업방법서  saeop_P400083-P400090_202609.pdf   → 가입나이(2.가·나), 가입금액(3.가), 월납, 고액계약 할인(6.가)
--   상품요약서  yoyak_P400083-P400090_202609.pdf   → 해약환급금 예시 (63~65쪽)
--   보험료 예시 = 적재한 요율표 값 (남 40세·1,000만 원·30년납·종신). SummarySeedIntegrationTest가 계산값과 대조
--
-- 검수 기준 (지민 + DA 2인, API v0.5)
--   1. 숫자와 조항 번호가 원문과 같은가
--   2. '단순화' 표시가 빠진 곳이 없는가
--   3. 지급 조건을 단정하지 않았는가
--
-- 검수를 마치면: 이 파일 맨 아래 "검수 완료 표시"에서 해당 상품의 주석을 풀고 검수자·검수일을 적어 PR로 올린다.
--   문장을 고쳤으면 위 INSERT의 문장도 같이 고친다. 그 PR 승인이 곧 검수 기록이다.
--
-- 범위 밖: 만기형 4종(4008700~4009000)과 당뇨안심(4007200)은 요약이 없다 → 404
-- =====================================================================

DELETE FROM product_summary
 WHERE version_id IN (SELECT id FROM product_version
                       WHERE product_code IN ('4008300', '4008400', '4008500', '4008600'));

-- 4008400 하나로OK 1종(일반가입) 표준형 (종신)
WITH s AS (
    INSERT INTO product_summary (version_id, status, one_line, drafted_by)
    SELECT id, 'DRAFT', '사망하면 가입금액을 받는 종신보험이에요. 1종(일반가입)·표준형이라 보험료를 내는 기간에 해약해도 해약환급금이 절반으로 줄지 않아요.', 'AI 초안'
      FROM product_version WHERE product_code = '4008400' AND effective_from = DATE '2026-09-16'
    RETURNING id
), sec AS (
    INSERT INTO product_summary_section (summary_id, sort_order, section_type, title, items)
    SELECT s.id, v.sort_order, v.section_type, v.title, v.items
      FROM s, (VALUES
        (1::smallint, 'COVERAGE', '보장 내용', ARRAY[
            '보험기간(종신, 평생) 중에 사망하면 가입금액에 플러스적립금을 더해 지급해요.',
            '플러스적립금은 공시이율에 따라 생기는 추가 적립금이에요. 없을 수도 있어요.',
            '사망보험금이 그동안 낸 보험료나 그때의 해약환급금보다 적으면 그 금액을 대신 지급해요.',
            '보험료를 내는 기간에 같은 원인으로 생긴 장해의 지급률 합계가 50% 이상이면, 다음 회차부터 보험료를 내지 않아도 보장이 이어져요. (납입면제)',
            '이 서비스는 모의 서비스라 사망보험금을 가입금액으로만 계산해요. (단순화)']),
        (2::smallint, 'ELIGIBILITY', '가입 조건', ARRAY[
            '1종(일반가입) 상품이에요.',
            '가입나이: 10년납 만 15~70세, 15년납 만 15~65세, 20년납 만 15~60세, 30년납 만 15~50세, 80세납 만 15~70세',
            '가입금액: 1,000만~4,000만 원 (500만 원 단위)',
            '나이는 보험나이로 계산해요. 생일에서 6개월 이상 지났으면 한 살을 더해요.',
            '보험료는 매달 내요. (월납)']),
        (3::smallint, 'PREMIUM_EXAMPLE', '보험료 예시', ARRAY[
            '남자 40세, 가입금액 1,000만 원, 30년납이면 월 18,190원이에요.',
            '같은 조건의 50%지급형은 월 16,580원이에요.',
            '보험료는 나이·성별·납입기간·가입금액에 따라 달라요. 내 조건은 보험료 계산에서 확인하세요.',
            '가입금액이 2,000만 원 이상이면 실제 상품은 주계약 보험료를 1~3% 할인해요. 이 서비스는 할인을 적용하지 않아요. (단순화)']),
        (4::smallint, 'SURRENDER_TYPE', '해약환급금 유형', ARRAY[
            '표준형이에요. 보험료를 내는 기간에 해약해도 해약환급금이 절반으로 줄지 않아요.',
            '대신 같은 조건의 50%지급형보다 보험료가 높아요.',
            '예시(남자 40세·1,000만 원·30년납): 10년 뒤에 해약하면 낸 돈의 82.1%를 돌려받아요. (상품요약서 63쪽)',
            '해약환급금은 산출방법서로 계산해요. 이 서비스는 상품요약서의 예시 금액만 보여 줘요.']),
        (5::smallint, 'CAUTION', '주의할 점', ARRAY[
            '보험료를 내지 못하면 납입기일이 속한 달의 다음다음 달 말일까지 기다려 줘요(유예기간). 말일이 영업일이 아니면 그다음 날까지인데, 이 서비스는 영업일을 따지지 않아요. (단순화)',
            '유예기간이 끝날 때까지 내지 않으면 그다음 날 계약이 해지돼요. 해지되기 전에 생긴 사고는 보장해요.',
            '예시 조건에서는 보험료를 내는 기간에 해약하면 돌려받는 돈이 낸 돈보다 적어요.',
            '고의로 자신을 해친 경우처럼 약관에서 정한 사유에는 보험금을 지급하지 않아요. 예외도 약관에 정해져 있어요.',
            '이 요약은 약관을 쉽게 풀어 쓴 글이에요. 실제 지급 여부와 금액은 약관과 심사 결과에 따라 정해져요.'])
      ) AS v (sort_order, section_type, title, items)
    RETURNING id, section_type
)
INSERT INTO product_summary_section_clause (section_id, clause_key, sort_order)
SELECT sec.id, c.clause_key, c.sort_order
  FROM sec
  JOIN (VALUES
        ('COVERAGE', 'ANNEX1', 1::smallint),
        ('COVERAGE', 'ART4_5', 2::smallint),
        ('COVERAGE', 'ART4_1', 3::smallint),
        ('SURRENDER_TYPE', 'ART34_1', 1::smallint),
        ('SURRENDER_TYPE', 'ART34_NOTE_C', 2::smallint),
        ('CAUTION', 'ART28_1', 1::smallint),
        ('CAUTION', 'ART5', 2::smallint)
  ) AS c (section_type, clause_key, sort_order) USING (section_type);

-- 4008300 하나로OK 1종(일반가입) 해약환급금 50%지급형 (종신)
WITH s AS (
    INSERT INTO product_summary (version_id, status, one_line, drafted_by)
    SELECT id, 'DRAFT', '사망하면 가입금액을 받는 종신보험이에요. 1종(일반가입)·해약환급금 50%지급형이라 보험료가 낮은 대신, 보험료를 내는 기간에 해약하면 해약환급금이 표준형의 절반 정도예요.', 'AI 초안'
      FROM product_version WHERE product_code = '4008300' AND effective_from = DATE '2026-09-16'
    RETURNING id
), sec AS (
    INSERT INTO product_summary_section (summary_id, sort_order, section_type, title, items)
    SELECT s.id, v.sort_order, v.section_type, v.title, v.items
      FROM s, (VALUES
        (1::smallint, 'COVERAGE', '보장 내용', ARRAY[
            '보험기간(종신, 평생) 중에 사망하면 가입금액에 플러스적립금을 더해 지급해요.',
            '플러스적립금은 공시이율에 따라 생기는 추가 적립금이에요. 없을 수도 있어요.',
            '사망보험금이 그동안 낸 보험료나 그때의 해약환급금보다 적으면 그 금액을 대신 지급해요.',
            '보험료를 내는 기간에 같은 원인으로 생긴 장해의 지급률 합계가 50% 이상이면, 다음 회차부터 보험료를 내지 않아도 보장이 이어져요. (납입면제)',
            '이 서비스는 모의 서비스라 사망보험금을 가입금액으로만 계산해요. (단순화)']),
        (2::smallint, 'ELIGIBILITY', '가입 조건', ARRAY[
            '1종(일반가입) 상품이에요.',
            '가입나이: 10년납 만 15~70세, 15년납 만 15~65세, 20년납 만 15~60세, 30년납 만 15~50세, 80세납 만 15~70세',
            '가입금액: 1,000만~4,000만 원 (500만 원 단위)',
            '나이는 보험나이로 계산해요. 생일에서 6개월 이상 지났으면 한 살을 더해요.',
            '보험료는 매달 내요. (월납)']),
        (3::smallint, 'PREMIUM_EXAMPLE', '보험료 예시', ARRAY[
            '남자 40세, 가입금액 1,000만 원, 30년납이면 월 16,580원이에요.',
            '같은 조건의 표준형은 월 18,190원이에요.',
            '보험료는 나이·성별·납입기간·가입금액에 따라 달라요. 내 조건은 보험료 계산에서 확인하세요.',
            '가입금액이 2,000만 원 이상이면 실제 상품은 주계약 보험료를 1~3% 할인해요. 이 서비스는 할인을 적용하지 않아요. (단순화)']),
        (4::smallint, 'SURRENDER_TYPE', '해약환급금 유형', ARRAY[
            '해약환급금 50%지급형이에요. 보험료를 내는 기간에 해약하면 표준형 예정 해약환급금의 50%에 플러스적립금을 더해 받아요.',
            '보험료를 다 낸 뒤에 해약하면 표준형 예정 해약환급금과 같은 금액에 플러스적립금을 더해 받아요.',
            '대신 같은 조건의 표준형보다 보험료가 낮아요.',
            '예시(남자 40세·1,000만 원·30년납): 10년 뒤에 해약하면 낸 돈의 45.0%를 돌려받아요. (상품요약서 64쪽)',
            '해약환급금은 산출방법서로 계산해요. 이 서비스는 상품요약서의 예시 금액만 보여 줘요.']),
        (5::smallint, 'CAUTION', '주의할 점', ARRAY[
            '보험료를 내지 못하면 납입기일이 속한 달의 다음다음 달 말일까지 기다려 줘요(유예기간). 말일이 영업일이 아니면 그다음 날까지인데, 이 서비스는 영업일을 따지지 않아요. (단순화)',
            '유예기간이 끝날 때까지 내지 않으면 그다음 날 계약이 해지돼요. 해지되기 전에 생긴 사고는 보장해요.',
            '예시 조건에서는 보험료를 내는 기간에 해약하면 돌려받는 돈이 낸 돈보다 적어요.',
            '고의로 자신을 해친 경우처럼 약관에서 정한 사유에는 보험금을 지급하지 않아요. 예외도 약관에 정해져 있어요.',
            '이 요약은 약관을 쉽게 풀어 쓴 글이에요. 실제 지급 여부와 금액은 약관과 심사 결과에 따라 정해져요.'])
      ) AS v (sort_order, section_type, title, items)
    RETURNING id, section_type
)
INSERT INTO product_summary_section_clause (section_id, clause_key, sort_order)
SELECT sec.id, c.clause_key, c.sort_order
  FROM sec
  JOIN (VALUES
        ('COVERAGE', 'ANNEX1', 1::smallint),
        ('COVERAGE', 'ART4_5', 2::smallint),
        ('COVERAGE', 'ART4_1', 3::smallint),
        ('SURRENDER_TYPE', 'ART34_NOTE_C', 1::smallint),
        ('SURRENDER_TYPE', 'ART34_1', 2::smallint),
        ('CAUTION', 'ART28_1', 1::smallint),
        ('CAUTION', 'ART5', 2::smallint)
  ) AS c (section_type, clause_key, sort_order) USING (section_type);

-- 4008600 하나로OK 2종(간편가입) 표준형 (종신)
WITH s AS (
    INSERT INTO product_summary (version_id, status, one_line, drafted_by)
    SELECT id, 'DRAFT', '사망하면 가입금액을 받는 종신보험이에요. 2종(간편가입)·표준형이라 보험료를 내는 기간에 해약해도 해약환급금이 절반으로 줄지 않아요.', 'AI 초안'
      FROM product_version WHERE product_code = '4008600' AND effective_from = DATE '2026-09-16'
    RETURNING id
), sec AS (
    INSERT INTO product_summary_section (summary_id, sort_order, section_type, title, items)
    SELECT s.id, v.sort_order, v.section_type, v.title, v.items
      FROM s, (VALUES
        (1::smallint, 'COVERAGE', '보장 내용', ARRAY[
            '보험기간(종신, 평생) 중에 사망하면 가입금액에 플러스적립금을 더해 지급해요.',
            '플러스적립금은 공시이율에 따라 생기는 추가 적립금이에요. 없을 수도 있어요.',
            '사망보험금이 그동안 낸 보험료나 그때의 해약환급금보다 적으면 그 금액을 대신 지급해요.',
            '보험료를 내는 기간에 같은 원인으로 생긴 장해의 지급률 합계가 50% 이상이면, 다음 회차부터 보험료를 내지 않아도 보장이 이어져요. (납입면제)',
            '이 서비스는 모의 서비스라 사망보험금을 가입금액으로만 계산해요. (단순화)']),
        (2::smallint, 'ELIGIBILITY', '가입 조건', ARRAY[
            '2종(간편가입) 상품이에요.',
            '가입나이(남자): 10년납 20~66세, 15년납 20~62세, 20년납 20~58세, 30년납 20~50세, 80세납 20~54세',
            '가입나이(여자): 10년납 20~70세, 15년납 20~65세, 20년납 20~60세, 30년납 20~50세, 80세납 20~70세',
            '가입금액: 65세 이하 1,000만~4,000만 원, 66세 이상 1,000만~2,000만 원 (500만 원 단위)',
            '나이는 보험나이로 계산해요. 생일에서 6개월 이상 지났으면 한 살을 더해요.',
            '보험료는 매달 내요. (월납)']),
        (3::smallint, 'PREMIUM_EXAMPLE', '보험료 예시', ARRAY[
            '남자 40세, 가입금액 1,000만 원, 30년납이면 월 20,230원이에요.',
            '같은 조건의 50%지급형은 월 18,470원이에요.',
            '보험료는 나이·성별·납입기간·가입금액에 따라 달라요. 내 조건은 보험료 계산에서 확인하세요.',
            '가입금액이 2,000만 원 이상이면 실제 상품은 주계약 보험료를 1~3% 할인해요. 이 서비스는 할인을 적용하지 않아요. (단순화)']),
        (4::smallint, 'SURRENDER_TYPE', '해약환급금 유형', ARRAY[
            '표준형이에요. 보험료를 내는 기간에 해약해도 해약환급금이 절반으로 줄지 않아요.',
            '대신 같은 조건의 50%지급형보다 보험료가 높아요.',
            '예시(남자 40세·1,000만 원·30년납): 10년 뒤에 해약하면 낸 돈의 81.4%를 돌려받아요. (상품요약서 64쪽)',
            '해약환급금은 산출방법서로 계산해요. 이 서비스는 상품요약서의 예시 금액만 보여 줘요.']),
        (5::smallint, 'CAUTION', '주의할 점', ARRAY[
            '보험료를 내지 못하면 납입기일이 속한 달의 다음다음 달 말일까지 기다려 줘요(유예기간). 말일이 영업일이 아니면 그다음 날까지인데, 이 서비스는 영업일을 따지지 않아요. (단순화)',
            '유예기간이 끝날 때까지 내지 않으면 그다음 날 계약이 해지돼요. 해지되기 전에 생긴 사고는 보장해요.',
            '예시 조건에서는 보험료를 내는 기간에 해약하면 돌려받는 돈이 낸 돈보다 적어요.',
            '고의로 자신을 해친 경우처럼 약관에서 정한 사유에는 보험금을 지급하지 않아요. 예외도 약관에 정해져 있어요.',
            '이 요약은 약관을 쉽게 풀어 쓴 글이에요. 실제 지급 여부와 금액은 약관과 심사 결과에 따라 정해져요.'])
      ) AS v (sort_order, section_type, title, items)
    RETURNING id, section_type
)
INSERT INTO product_summary_section_clause (section_id, clause_key, sort_order)
SELECT sec.id, c.clause_key, c.sort_order
  FROM sec
  JOIN (VALUES
        ('COVERAGE', 'ANNEX1', 1::smallint),
        ('COVERAGE', 'ART4_5', 2::smallint),
        ('COVERAGE', 'ART4_1', 3::smallint),
        ('SURRENDER_TYPE', 'ART34_1', 1::smallint),
        ('SURRENDER_TYPE', 'ART34_NOTE_C', 2::smallint),
        ('CAUTION', 'ART28_1', 1::smallint),
        ('CAUTION', 'ART5', 2::smallint)
  ) AS c (section_type, clause_key, sort_order) USING (section_type);

-- 4008500 하나로OK 2종(간편가입) 해약환급금 50%지급형 (종신)
WITH s AS (
    INSERT INTO product_summary (version_id, status, one_line, drafted_by)
    SELECT id, 'DRAFT', '사망하면 가입금액을 받는 종신보험이에요. 2종(간편가입)·해약환급금 50%지급형이라 보험료가 낮은 대신, 보험료를 내는 기간에 해약하면 해약환급금이 표준형의 절반 정도예요.', 'AI 초안'
      FROM product_version WHERE product_code = '4008500' AND effective_from = DATE '2026-09-16'
    RETURNING id
), sec AS (
    INSERT INTO product_summary_section (summary_id, sort_order, section_type, title, items)
    SELECT s.id, v.sort_order, v.section_type, v.title, v.items
      FROM s, (VALUES
        (1::smallint, 'COVERAGE', '보장 내용', ARRAY[
            '보험기간(종신, 평생) 중에 사망하면 가입금액에 플러스적립금을 더해 지급해요.',
            '플러스적립금은 공시이율에 따라 생기는 추가 적립금이에요. 없을 수도 있어요.',
            '사망보험금이 그동안 낸 보험료나 그때의 해약환급금보다 적으면 그 금액을 대신 지급해요.',
            '보험료를 내는 기간에 같은 원인으로 생긴 장해의 지급률 합계가 50% 이상이면, 다음 회차부터 보험료를 내지 않아도 보장이 이어져요. (납입면제)',
            '이 서비스는 모의 서비스라 사망보험금을 가입금액으로만 계산해요. (단순화)']),
        (2::smallint, 'ELIGIBILITY', '가입 조건', ARRAY[
            '2종(간편가입) 상품이에요.',
            '가입나이(남자): 10년납 20~66세, 15년납 20~62세, 20년납 20~58세, 30년납 20~50세, 80세납 20~54세',
            '가입나이(여자): 10년납 20~70세, 15년납 20~65세, 20년납 20~60세, 30년납 20~50세, 80세납 20~70세',
            '가입금액: 65세 이하 1,000만~4,000만 원, 66세 이상 1,000만~2,000만 원 (500만 원 단위)',
            '나이는 보험나이로 계산해요. 생일에서 6개월 이상 지났으면 한 살을 더해요.',
            '보험료는 매달 내요. (월납)']),
        (3::smallint, 'PREMIUM_EXAMPLE', '보험료 예시', ARRAY[
            '남자 40세, 가입금액 1,000만 원, 30년납이면 월 18,470원이에요.',
            '같은 조건의 표준형은 월 20,230원이에요.',
            '보험료는 나이·성별·납입기간·가입금액에 따라 달라요. 내 조건은 보험료 계산에서 확인하세요.',
            '가입금액이 2,000만 원 이상이면 실제 상품은 주계약 보험료를 1~3% 할인해요. 이 서비스는 할인을 적용하지 않아요. (단순화)']),
        (4::smallint, 'SURRENDER_TYPE', '해약환급금 유형', ARRAY[
            '해약환급금 50%지급형이에요. 보험료를 내는 기간에 해약하면 표준형 예정 해약환급금의 50%에 플러스적립금을 더해 받아요.',
            '보험료를 다 낸 뒤에 해약하면 표준형 예정 해약환급금과 같은 금액에 플러스적립금을 더해 받아요.',
            '대신 같은 조건의 표준형보다 보험료가 낮아요.',
            '예시(남자 40세·1,000만 원·30년납): 10년 뒤에 해약하면 낸 돈의 44.6%를 돌려받아요. (상품요약서 65쪽)',
            '해약환급금은 산출방법서로 계산해요. 이 서비스는 상품요약서의 예시 금액만 보여 줘요.']),
        (5::smallint, 'CAUTION', '주의할 점', ARRAY[
            '보험료를 내지 못하면 납입기일이 속한 달의 다음다음 달 말일까지 기다려 줘요(유예기간). 말일이 영업일이 아니면 그다음 날까지인데, 이 서비스는 영업일을 따지지 않아요. (단순화)',
            '유예기간이 끝날 때까지 내지 않으면 그다음 날 계약이 해지돼요. 해지되기 전에 생긴 사고는 보장해요.',
            '예시 조건에서는 보험료를 내는 기간에 해약하면 돌려받는 돈이 낸 돈보다 적어요.',
            '고의로 자신을 해친 경우처럼 약관에서 정한 사유에는 보험금을 지급하지 않아요. 예외도 약관에 정해져 있어요.',
            '이 요약은 약관을 쉽게 풀어 쓴 글이에요. 실제 지급 여부와 금액은 약관과 심사 결과에 따라 정해져요.'])
      ) AS v (sort_order, section_type, title, items)
    RETURNING id, section_type
)
INSERT INTO product_summary_section_clause (section_id, clause_key, sort_order)
SELECT sec.id, c.clause_key, c.sort_order
  FROM sec
  JOIN (VALUES
        ('COVERAGE', 'ANNEX1', 1::smallint),
        ('COVERAGE', 'ART4_5', 2::smallint),
        ('COVERAGE', 'ART4_1', 3::smallint),
        ('SURRENDER_TYPE', 'ART34_NOTE_C', 1::smallint),
        ('SURRENDER_TYPE', 'ART34_1', 2::smallint),
        ('CAUTION', 'ART28_1', 1::smallint),
        ('CAUTION', 'ART5', 2::smallint)
  ) AS c (section_type, clause_key, sort_order) USING (section_type);

-- 넣은 건수 확인: 상품 버전을 못 찾으면 위 INSERT가 0건으로 조용히 끝나므로 여기서 멈춘다
DO $$
BEGIN
    IF (SELECT count(*) FROM product_summary s JOIN product_version v ON v.id = s.version_id
         WHERE v.product_code IN ('4008300', '4008400', '4008500', '4008600')) <> 4 THEN
        RAISE EXCEPTION 'summary_seed: 요약 4건이 들어가지 않았습니다 (product_seed의 2026-09-16 버전 확인)';
    END IF;
END $$;

-- =====================================================================
-- 검수 완료 표시 — 검수를 마친 상품만 주석을 풀고 <검수자>, <검수일>을 채운다
-- =====================================================================
-- UPDATE product_summary SET status = 'REVIEWED', reviewed_by = '<검수자 2인>', reviewed_at = DATE '<YYYY-MM-DD>'
--  WHERE version_id = (SELECT id FROM product_version WHERE product_code = '4008400' AND effective_from = DATE '2026-09-16');
-- UPDATE product_summary SET status = 'REVIEWED', reviewed_by = '<검수자 2인>', reviewed_at = DATE '<YYYY-MM-DD>'
--  WHERE version_id = (SELECT id FROM product_version WHERE product_code = '4008300' AND effective_from = DATE '2026-09-16');
-- UPDATE product_summary SET status = 'REVIEWED', reviewed_by = '<검수자 2인>', reviewed_at = DATE '<YYYY-MM-DD>'
--  WHERE version_id = (SELECT id FROM product_version WHERE product_code = '4008600' AND effective_from = DATE '2026-09-16');
-- UPDATE product_summary SET status = 'REVIEWED', reviewed_by = '<검수자 2인>', reviewed_at = DATE '<YYYY-MM-DD>'
--  WHERE version_id = (SELECT id FROM product_version WHERE product_code = '4008500' AND effective_from = DATE '2026-09-16');
