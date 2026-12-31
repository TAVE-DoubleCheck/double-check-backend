# 해약환급금 예시표 `GET /api/products/{productCode}/surrender-examples`

상품요약서에 공시된 해약환급금(보험을 중간에 해지할 때 돌려받는 돈) 예시표를 그대로 내려준다. (API v0.5 N2)
로그인 불필요, 읽기 전용.

보험 시뮬레이션은 하나로OK 종신 4종만 지원한다. **당뇨안심처럼 시뮬레이션이 없는 상품도 환급금 흐름을 보여 주려고** 만들었다.

## 언제 부르나

상품 상세의 `surrenderExampleAvailable`이 `true`일 때만 부른다.

| 상품 | 예시표 | 시뮬레이션 |
|---|---|---|
| 하나로OK 종신 4종 | 있음 | 있음 → 시뮬레이션 화면을 쓴다 |
| 당뇨안심 (4007200) | 있음 | 없음 → **이 API를 쓴다** |
| 하나로OK 만기형 4종 | 없음 → 404 | 없음 |

## 응답 (당뇨안심, 일부 시점 생략)

```json
{
  "productCode": "4007200",
  "condition": {
    "sex": "M", "joinAge": 40, "amount": 10000000, "payTermYears": 20,
    "insureTerm": "80세 만기", "monthlyPremium": 18100, "assumedDisclosedRate": 0.025
  },
  "points": [
    { "elapsedYears": 10, "age": 50, "paidUp": false, "matured": false,
      "paidTotal": 2172000, "minAmount": 1377000, "amount": 1377000,
      "rate": 63.4, "difference": -795000,
      "description": "10년 후 해약하면 낸 돈보다 795,000원 적게 돌려받아요." },
    { "elapsedYears": 40, "age": 80, "paidUp": true, "matured": true,
      "paidTotal": 4344000, "minAmount": 0, "amount": 0,
      "rate": 0.0, "difference": -4344000,
      "description": "40년 후 만기(80세)에는 돌려받는 돈이 없어요." }
  ],
  "notices": ["상품요약서에 공시된 예시예요. …", "공시된 시점 중 20년 후의 환급금이 가장 많고, 그 뒤로는 줄어들어요.", "…"],
  "source": { "document": "yoyak_P400072_2504", "page": 28 }
}
```

| 필드 | 뜻 |
|---|---|
| `condition` | 예시의 기준 조건. **화면에 반드시 같이 보여 준다.** 이 조건이 아니면 금액이 다르다 |
| `condition.assumedDisclosedRate` | 예시가 가정한 공시이율 (0.025 = 연 2.5%) |
| `points[].paidTotal` | 그때까지 낸 보험료 합계 |
| `points[].amount` / `minAmount` | 예시 해약환급금 / 공시이율이 내려가도 보장되는 최저 금액 |
| `points[].rate` | 환급률(%) = `amount ÷ paidTotal`. 시뮬레이션과 같은 반올림 |
| `points[].difference` | `amount − paidTotal`. 음수면 낸 돈보다 적게 받는다 |
| `points[].paidUp` / `matured` | 보험료를 다 낸 시점인가 / 보험이 끝나는 시점(만기)인가 |
| `points[].description` | 화면에 그대로 쓸 문장 (고정 틀, AI 아님) |
| `notices` | 화면 아래에 그대로 보여 줄 안내 |

## 오류

| 상황 | 응답 |
|---|---|
| 없는 상품코드 | 404 `PRODUCT_NOT_FOUND` |
| 예시표가 없는 상품 | 404 `SURRENDER_EXAMPLE_NOT_FOUND` |

## 정한 것

- **내 조건으로 바꿔 계산하지 않는다.** 환급금 계산식(산출방법서)은 공개되지 않는다. 그래서 요청에 나이·금액을 받지 않는다.
- **공시되지 않은 시점(2년, 4년 등)을 추정하지 않는다.** 그래프로 그릴 때도 점만 찍거나 막대로 보여 준다.
- **줄어드는 상품은 줄어든다고 알린다.** 당뇨안심은 다 낸 뒤에도 환급금이 줄어 만기에 0원이다.
  "오래 유지하면 돌려받는다"로 읽히지 않도록 마지막 시점이 최고액보다 적으면 `notices`에 안내가 붙는다.

## 테스트

`SurrenderExampleIntegrationTest` — 상품요약서 원문 값, 만기·완납 표시, 상세의 `surrenderExampleAvailable`과 전 상품 일치, 시뮬레이션과 환급률 일치
