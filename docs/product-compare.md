# 상품 비교 API (N3)

상품 2~3개를 **같은 조건으로 다시 계산해** 비교 표를 만든다. 로그인 불필요, 읽기 전용.

```
GET /api/products/compare?codes=4008400,4008300,4007200&birthDate=1986-10-01&sex=M&amount=10000000&payTermYears=30
```

## 요청

| 이름 | 설명 |
|---|---|
| `codes` | 상품코드 2~3개, 쉼표 구분. 응답 열 순서 = 요청 순서 |
| `birthDate` | `YYYY-MM-DD` (보험나이 계산) |
| `sex` | `M` \| `W` |
| `amount` | 가입금액(원) |
| `payTermYears` | 10 \| 15 \| 20 \| 30 |

## 응답 (열 1개)

```json
{
  "productCode": "4008400",
  "productName": "(무)하나로표준1종종신",
  "available": true,
  "unavailableReason": null,
  "unavailableMessage": null,
  "monthlyPremium": 18190,
  "insureTerm": { "type": "WHOLE_LIFE", "toAge": null },
  "payTermOptions": [10, 15, 20, 30],
  "coverages": ["사망보험금"],
  "premiumWaiver": "보험료 납입기간 중 … 합산 장해지급률이 50% 이상인 … 납입을 면제합니다.",
  "joinType": "GENERAL",
  "surrenderType": "STANDARD",
  "surrenderRateAt10y": {
    "basis": "EXAMPLE_EXACT",
    "rate": 82.1,
    "exampleCondition": { "sex": "M", "age": 40, "amount": 10000000, "payTermYears": 30 }
  },
  "simulationSupported": true,
  "subscribable": true
}
```

전체 모양: `{ "condition": {...}, "columns": [...], "assumptions": ["..."] }`

- `null`은 화면에서 "—"로 표시한다.
- 조건에 안 맞는 상품은 오류가 아니라 **그 열만** `available: false`로 내려간다.
- [가입하기]는 `subscribable`과 `available`이 모두 true일 때만 켠다. 당뇨안심은 계산만 되고 가입은 안 된다.
- 환급률을 낸 돈에 곱해 금액을 만들지 않는다. `REFERENCE_RATE`는 다른 조건의 참고값이다.

### unavailableReason

| 값 | 뜻 |
|---|---|
| `PAY_TERM_NOT_AVAILABLE` | 나이는 되지만 고른 납입기간이 안 됨 → `payTermOptions` 안내 |
| `AGE_NOT_ALLOWED` | 이 나이·성별로 가입할 수 있는 납입기간이 없음 |
| `AMOUNT_OUT_OF_RANGE` | 가입금액 한도 밖 |
| `AMOUNT_NOT_UNIT_MULTIPLE` | 가입 단위의 배수가 아님 |
| `COMPARE_NOT_SUPPORTED` | 비교 대상이 아닌 상품 (만기형 하나로OK 4종) |
| `NO_EFFECTIVE_VERSION` | 오늘 유효한 버전이 없음 |

### 요청 전체가 거절되는 경우

| 상태 | code | 경우 |
|---|---|---|
| 400 | `COMPARE_COUNT_INVALID` | 상품이 2~3개가 아님 |
| 400 | `VALIDATION_ERROR` | 같은 상품 중복, 형식 오류 |
| 400 | `PAY_TERM_NOT_SUPPORTED` | 10·15·20·30년납이 아님 |
| 400 | `BIRTH_DATE_IN_FUTURE` | 생년월일이 업무 날짜보다 뒤 |
| 404 | `PRODUCT_NOT_FOUND` | 없는 상품코드 |

## 계산 기준

- 월 보험료 = `QuoteService.estimate`, 환급률 = `EstimateCalculator`. **계산식을 새로 만들지 않아** 상세·시뮬레이션과 같은 값이다.
- 환급률은 `seed/reference_seed.sql`의 예시표에서 읽는다. 이 시드가 없으면 환급률이 전부 `NOT_AVAILABLE`이고 당뇨안심 가입금액 한도도 적용되지 않는다.
- 하나로OK 예시표는 30년납, 당뇨안심은 20년납이다. 납입기간이 다르면 환급률은 없다.
- 당뇨안심은 **80세 만기로 고정**한다 (추천 계산과 같은 기준, 단순화). 가입 나이가 예시(40세)와 다르면 보험기간도 달라지므로 환급률을 주지 않는다.
- 플러스보험기간 급부는 보장 목록에서 제외한다 (단순화).

## 테스트

```bash
./gradlew test --tests '*CompareApiIntegrationTest'
```
