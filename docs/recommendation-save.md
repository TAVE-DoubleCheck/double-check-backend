# 추천 저장 (API v0.5 N5~N7, BE B)

로그인 고객이 추천 결과 화면에서 **결과 저장**을 누르면 서버가 같은 입력으로 다시 계산해서 저장한다.
추천 계산(N4, 경진)은 저장하지 않는다.

| Method | Endpoint | 내용 |
|---|---|---|
| POST | `/api/me/recommendations` | 저장 (N5) → 201, `Location: /api/me/recommendations/{id}` |
| GET | `/api/me/recommendations?page=0&size=20` | 내 저장 목록, 최근 순 (N6) → `{ items, page, size, total }` |
| GET | `/api/me/recommendations/{id}` | 상세 (N7). 남의 추천은 404 |

## 저장 순서 (경진 님과 합의, 2026-12-13)

1. **건강 정보 먼저 검사** — 요청에 `health`가 있으면 계산 서비스를 부르지 않고 400 `HEALTH_INFO_NOT_SAVABLE`
2. **건강 정보 없이 다시 계산** — 화면에서 본 결과는 받지 않는다. 입력만 받아 N4 계산을 `health = null`로 호출
3. **계산 결과의 `savable` 확인** — false면 409 `RECOMMENDATION_NOT_SAVABLE`, 저장 없음
4. **저장** — 입력 조건(birthDate, sex, budgetWon, purpose, keepPlan) + `ruleVersion` + 순위(rank, productCode, monthlyPremium, reasonCodes, reasonTexts)

건강 정보는 DB·응답·로그 어디에도 남지 않는다 (테이블에 컬럼 자체가 없음, `HealthInfo.toString()`도 값을 숨김).
순위·이유만 남겨도 병력이 역추적될 수 있기 때문 (추천규칙 v0 2장).

## 요청 (N4 계산 요청과 같은 본문)

```json
{ "birthDate": "1986-10-01", "sex": "M", "budgetWon": 50000, "purpose": "DEATH", "keepPlan": "KEEP_TO_END" }
```

- FE는 `health`를 **빼고** 보낸다. 건강 정보를 입력한 화면에서는 저장 버튼을 숨기거나 "건강 정보 없이 다시 계산 후 저장" 안내
- purpose: `DEATH` / `DIABETES` / `UNKNOWN`, keepPlan: `KEEP_TO_END` / `MAY_CANCEL` / `UNKNOWN`

## 응답 (저장·상세)

```json
{
  "id": 12, "createdAt": "2026-12-16T05:00:00Z", "ruleVersion": "v0",
  "condition": { "birthDate": "1986-10-01", "sex": "M", "budgetWon": 50000, "purpose": "DEATH", "keepPlan": "KEEP_TO_END" },
  "items": [
    { "rank": 1, "productCode": "4008700", "monthlyPremium": 16580,
      "reasonCodes": ["PURPOSE_DEATH", "TYPE_50_KEEP_TO_END"],
      "reasonTexts": ["가족 대비 사망 보장을 원하셔서 ...", "끝까지 낼 계획이면 ..."] }
  ]
}
```

목록의 한 줄: `id, createdAt, ruleVersion, budgetWon, purpose, keepPlan, productCodes[]` (순위대로).

## 정한 것 / 팀 확인 필요

| 항목 | 지금 동작 | 근거 |
|---|---|---|
| 같은 조건으로 두 번 저장 | 2건 (저장 이력) | v0.5 8장 3번 제안 — 확정 필요 |
| `health`가 전부 `NOT_PROVIDED` | **거절(400)** | v0.5 8장 4번 미확정. `recommendation.save.allow-all-not-provided-health: true`로 바꾸면 허용 (판단은 `HealthSavePolicy` 한 곳) |
| 남의 추천 조회 | 404 (존재 숨김) | v0.5 8장 8번 제안 |
| 추천 계산 엔진을 제거한 경우 | 저장만 503 `RECOMMENDATION_UNAVAILABLE`, 목록·상세는 동작 | 정상 구성에서는 규칙 v0.1 엔진 연결 |
| 저장 당시 문장(reasonTexts) | 같이 저장 | 규칙이 바뀌어도 그때 보여 준 문장 그대로 다시 표시 |

## N4 연결 (경진 님 코드가 들어오면)

저장 코드는 `recommendation.saved.port.RecommendationCalculator` 인터페이스만 본다.
N4의 DTO·서비스와 어댑터는 [추천 계산 기반 구조](recommendation-calculation.md)에 준비되어 있다.
실제 `RuleBasedRecommendationEngine`이 등록되어 N4와 같은 계산으로 저장한다. 엔진이 없는 구성에서는 기존 503을 유지한다.
저장 코드·테스트는 고치지 않는다. 아래는 연결 구조 예시이다.

```java
@Component
class RecommendationCalculatorAdapter implements RecommendationCalculator {
    private final 경진님의추천서비스 service;
    public Result calculate(Request req) {
        // req → N4 요청 DTO, N4 응답 DTO → Result 로 옮겨 담기만
    }
}
```

N4가 같은 입출력 모양(enum 이름 포함)을 쓰면 N4 쪽 enum을 그대로 쓰도록 바꿔도 된다.
