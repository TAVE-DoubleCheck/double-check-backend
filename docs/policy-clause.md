# 약관 조항 조회 `GET /api/policy-clauses`

> 담당 BE A · DB 변경 없음 (V8 `policy_clause` + `seed/reference_seed.sql` 사용)

## 왜 필요한가
청구 접수·승인·거절·지급 응답에는 근거 이름표 `eventCodes`가 붙는다 (`docs/claim-event-code.md`).
이름표만으로는 화면에 "약관 제28조 제1항"과 설명을 보여 줄 수 없어서, 이름표로 조항을 찾는 API를 둔다.

## 요청 (로그인 필요)
```
GET /api/policy-clauses?eventCodes=DEATH_PAID,CONTRACT_TERMINATED_BY_DEATH
```
- `eventCodes`: 청구 응답의 값을 쉼표로 이어 그대로 보낸다
- 생략하면 전체 16개. 빈 값이면 빈 배열 (근거 조항이 없는 결과)

## 응답 (배열, 요청한 순서대로)

| 필드 | 뜻 |
|---|---|
| `eventCode` | 결과 이름표 |
| `clauseId` | 조항 식별자 (예: `ART28_1`) |
| `reference` | 화면에 쓸 조항 번호 (예: `제28조 제1항`). 별표는 제목 |
| `title` | 조항 제목 |
| `plainSummary` | 팀이 쓴 쉬운 설명. 먼저 보여 준다 |
| `originalText` | 약관 원문 ("원문 보기") |
| `sourcePage` | 약관 PDF 쪽 |

## 오류
없는 이름표가 하나라도 있으면 404 `CLAUSE_NOT_FOUND`. 일부만 돌려주면 근거가 빠진 것을 모르고 지나가기 때문이다.
`reference_seed.sql`을 넣지 않은 DB도 404가 난다.

## 한계
하나로OK보험 약관만 들어 있다. 가입·청구가 되는 상품이 하나로OK 종신 4종뿐이라 지금은 충분하다.
