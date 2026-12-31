# 약관 요약 `GET /api/products/{productCode}/summary`

상품 상세의 [AI 약관 요약 보기]에 쓰는 API다. (API v0.5 N1)

**서버는 AI를 부르지 않는다.** 요약은 미리 써 둔 글이고, 사람이 검수한 것만 화면으로 나간다.
"AI 요약"이라는 이름은 초안을 AI가 썼다는 뜻이다. 그래서 응답이 느려지거나 매번 달라지는 일이 없다.

## 1. 지금 상태

| 상품 | 요약 | API 응답 |
|---|---|---|
| 종신 4종 (4008300·4008400·4008500·4008600) | **초안(DRAFT)** — 검수 전 | 404 `SUMMARY_NOT_FOUND` |
| 만기형 4종 (4008700~4009000), 당뇨안심 (4007200) | 없음 | 404 `SUMMARY_NOT_FOUND` |

검수를 마치기 전까지는 모든 상품이 404다. 화면은 상품 상세의 `summaryAvailable`이 `true`일 때만 버튼을 보여 주면 된다.

## 2. 요청과 응답

```
GET /api/products/4008400/summary        로그인 불필요
```

```json
{
  "productCode": "4008400",
  "versionId": 2,
  "reviewedAt": "2026-12-10",
  "oneLine": "사망하면 가입금액을 받는 종신보험이에요. …",
  "sections": [
    {
      "type": "COVERAGE",
      "title": "보장 내용",
      "items": ["보험기간(종신, 평생) 중에 사망하면 …", "…"],
      "clauseIds": ["ANNEX1", "ART4_5", "ART4_1"],
      "clauses": [
        { "clauseId": "ART4_5", "reference": "제4조 제5항", "title": "사망보험금 최저 보장",
          "plainSummary": "사망보험금이 그동안 낸 보험료나 …", "sourcePage": 54 }
      ]
    }
  ],
  "termsUrl": "https://…"
}
```

| 필드 | 뜻 |
|---|---|
| `versionId` | 이 요약이 설명하는 상품 버전. **오늘(업무 날짜) 유효한 버전**이다 |
| `reviewedAt` | 검수일 (위 예시의 날짜는 형식용) |
| `sections[].type` | `COVERAGE` 보장 내용 → `ELIGIBILITY` 가입 조건 → `PREMIUM_EXAMPLE` 보험료 예시 → `SURRENDER_TYPE` 해약환급금 유형 → `CAUTION` 주의할 점. 이 순서로 내려간다 |
| `sections[].items` | 화면에 순서대로 보여 줄 문장 |
| `sections[].clauseIds` | 근거 약관 조항 키. 근거가 약관이 아닌 섹션(가입 조건·보험료 예시)은 빈 배열 |
| `sections[].clauses` | 같은 조항의 표시용 정보. `reference`는 "제28조 제1항"처럼 읽는 번호, `sourcePage`는 약관 PDF 쪽 |
| `termsUrl` | 약관 원문 주소. 없으면 null |

오류

| 상황 | 응답 |
|---|---|
| 없는 상품코드 | 404 `PRODUCT_NOT_FOUND` |
| 오늘 유효한 버전이 없음 | 409 `NO_EFFECTIVE_VERSION` |
| 검수 완료 요약이 없음 (초안만 있음, 반려됨, 아예 없음) | 404 `SUMMARY_NOT_FOUND` |

## 3. 기존 문서(API v0.5)와 다른 점

- `clauseIds` 형식: v0.5 예시는 `P400084-4-1`이었지만 "확인 필요"였다. 실제 `policy_clause.clause_key` 형식인 **`ART4_1`** 을 쓴다.
- `sections[].clauses`를 **추가**했다. 화면이 조항 번호와 제목을 보여 주려면 조항을 따로 조회해야 했기 때문이다.
- 섹션 종류에서 `ONE_LINE`을 **뺐다.** 한 줄 요약은 섹션이 아니라 `oneLine` 필드로 내려간다.

## 4. 정합성 — 무엇이 지켜지는가

| 규칙 | 지키는 곳 |
|---|---|
| 검수 전 요약은 화면에 나가지 않는다 | 조회 쿼리가 전부 `status = 'REVIEWED'` 조건 |
| 검수자·검수일 없이는 검수 완료가 될 수 없다 | DB CHECK `ck_product_summary_review` |
| 한 버전에 화면으로 나가는 요약은 하나 | DB 부분 유니크 인덱스 `ux_product_summary_reviewed` |
| 요약에 없는 조항 번호를 적을 수 없다 | `policy_clause` FK |
| 요약은 상품이 아니라 **버전**에 붙는다 | `version_id` FK. 약관이 바뀌어 새 버전이 생기면 그 버전의 요약을 새로 검수하기 전까지 404 |
| 요약 속 보험료·환급률이 계산값·공시값과 같다 | `ProductSummaryIntegrationTest`가 요율표·예시표와 대조 |

마지막 줄이 중요하다. 요약에 적힌 "월 18,190원"은 사람이 옮겨 적은 숫자라 틀릴 수 있다.
테스트가 `QuoteService` 계산값과 비교하므로, 요율을 다시 적재해 값이 달라지면 테스트가 실패한다.

## 5. 검수 방법 (지민 + DA 2인)

초안은 `seed/summary_seed.sql`에 있다. 이 파일을 근거 문서와 대조한다.

검수 기준
1. 숫자와 조항 번호가 원문과 같은가
2. "단순화" 표시가 빠진 곳이 없는가
3. 지급 조건을 단정하지 않았는가

특히 사람이 봐야 하는 곳 (테스트가 확인하지 못함)
- **가입나이·가입금액** — 사업방법서 2.가·나, 3.가와 대조. 1종의 "만 15세"와 보험나이 설명이 함께 있어 헷갈리지 않는지
- **플러스적립금 설명** — 약관 제2조 3호와 대조
- **납입면제 문장** — 약관 제4조 ①과 대조
- **"50%지급형보다 보험료가 높아요/낮아요"** — 전 연령·전 납입기간에서 성립하는지 (적재 검증 결과로 확인)

검수를 마치면
1. 고칠 문장이 있으면 `seed/summary_seed.sql`의 INSERT 문장을 고친다.
2. 같은 파일 맨 아래 "검수 완료 표시"에서 해당 상품의 주석을 풀고 검수자 2인과 검수일을 적는다.
3. PR로 올린다. **그 PR의 승인이 검수 기록**이다.
4. 병합 후 배포 DB에 `seed/summary_seed.sql`을 다시 실행한다. (다시 실행해도 중복되지 않는다)

## 6. 데이터 넣기

```bash
docker compose exec -T postgres psql -U insurance -d insurance -v ON_ERROR_STOP=1 -f - < seed/summary_seed.sql
```

`product_seed` → `reference_seed` 다음에 넣는다 (`policy_clause` FK). 이 파일은 여러 번 실행해도 된다.

## 7. 범위 밖

- 요약 등록·검수 API (N11) — 상품이 4개라 시드 파일과 PR로 대신한다.
- 만기형 4종과 당뇨안심의 요약 — 당뇨안심은 `policy_clause`에 약관 조항이 없어 근거 조항을 달 수 없다.
