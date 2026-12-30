# 내 계약 해약 예상 API

가입한 계약을 **지금 해약하면 / 나중에 해약하면** 얼마를 돌려받는지 보여 준다.
읽기 전용이며 실제 해약은 하지 않는다. 계약·청구서·장부를 바꾸지 않는다.

```
GET /api/contracts/{contractId}/surrender-estimate      (로그인 필요)
```

내 계약만 볼 수 있고 남의 계약은 404 `CONTRACT_NOT_FOUND`. 직원은 모든 계약을 볼 수 있다.

## 화면에서 나누는 기준: `basis`

| basis | 계약 | 화면 |
|---|---|---|
| `EXAMPLE_EXACT` | 예시 조건과 같음 (남 40세 · 1,000만 원 · 30년납) | 금액 + 환급률 |
| `REFERENCE_RATE` | 30년납이지만 나이·성별·금액이 다름 | 환급률(%)만, "예시 조건 기준" 표시 |
| `NOT_AVAILABLE` | 30년납이 아님 | "예시 없음" |

환급률에 낸 돈을 곱해 금액을 만들지 않는다. 환급률은 나이·성별·금액마다 달라서 틀린 금액이 된다.

## 응답 예 (예시 조건, 가입 후 3년)

```json
{
  "contractId": 12,
  "status": "ACTIVE",
  "basisDate": "2029-11-30",
  "available": true,
  "unavailableReason": null,
  "basis": "EXAMPLE_EXACT",
  "exampleCondition": { "sex": "M", "age": 40, "amount": 10000000, "payTermYears": 30 },
  "now": {
    "elapsedMonths": 35,
    "paidInstallments": 36,
    "paidTotal": 654840,
    "hasOverdue": false,
    "amount": 372710,
    "rate": 56.9,
    "difference": -282130,
    "previousPoint": { "elapsedYears": 3, "date": "2029-12-01", "paidTotal": 654840, "amount": 372710, "rate": 56.9, "difference": -282130, "description": "..." },
    "description": "지금까지 654,840원을 냈어요. 지금 해약하면 372,710원을 돌려받아요. 낸 돈보다 282,130원 적어요."
  },
  "later": [
    { "elapsedYears": 5, "date": "2031-12-01", "paidTotal": 1091400, "amount": 848610, "rate": 77.8, "difference": -242790, "description": "..." }
  ],
  "notices": ["예상 금액만 보여 드려요. 실제 해약은 이 서비스에서 지원하지 않아요.", "..."]
}
```

(`later`는 5·7·10·20·30년까지 이어진다)

- `null`은 화면에서 "—"로 표시한다.
- `description`과 `notices`는 그대로 보여 주면 된다. 서버가 계산한 값만 넣은 고정 문장이다 (AI 아님).
- `now.amount`가 `null`이면 지금 시점은 공시에 없는 때다. `now.previousPoint`와 `later[0]`(앞뒤 시점)을 보여 준다.
- `later`에는 공시된 시점만 있다. 2년·4년은 없다.

### available = false

오류가 아니라 200으로 내려간다. `now`는 null, `later`는 빈 배열.

| unavailableReason | 계약 상태 |
|---|---|
| `NOT_STARTED` | 청약 중 |
| `ENDED` | 실효·종료·불성립 |
| `PREMIUM_WAIVED` | 납입면제 (예시표의 "매달 납부" 가정과 맞지 않음) |

## "지금" 금액이 나오는 날

예시표의 "3년 경과"는 36회를 내고 37회차를 내기 전이다. 그래서 아래를 모두 만족할 때만 `now.amount`가 나온다.

- 계약일부터 N년이 되는 날 또는 그 전날
- 납부 회차가 정확히 12 × N회
- 납입기일이 지난 미납이 없음

자동이체를 켜면 N년이 되는 날 다음 회차까지 바로 납부된다. **시연할 때는 업무 날짜를 N년이 되기 하루 전으로 옮긴다.**

## 단순화

- 실효 계약도 약관상 해약환급금이 있지만 여기서는 보여 주지 않는다.
- 사망보험금과 플러스적립금은 다루지 않는다.
- 산출방법서를 구하면 공시 시점 사이도 계산할 수 있다 (2단계).

## 테스트

```bash
./gradlew test --tests '*SurrenderEstimateIntegrationTest'
```
