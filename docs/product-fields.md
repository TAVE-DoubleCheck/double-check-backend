# 상품 목록·상세의 화면용 필드와 시뮬레이션 설명 문장

화면이 상품코드를 보고 직접 판단하던 것(어느 상품군인지, 1종인지 2종인지, 버튼을 보여 줄지)과
시뮬레이션 결과를 설명하는 문장을 서버가 내려준다. 기존 필드는 그대로이고 **필드만 추가**했다. (API v0.5 C1·C2)

## 1. 상품 목록 `GET /api/products`

```
GET /api/products                       전체
GET /api/products?category=WHOLE_LIFE   종신보험만
GET /api/products?category=DISEASE      질병보험만
```

`category`에 없는 값을 보내면 400 `VALIDATION_ERROR`.

항목마다 추가된 필드:

| 필드 | 값 | 뜻 |
|---|---|---|
| `category` | `WHOLE_LIFE` \| `DISEASE` \| null | 상품군. 탭·필터에 쓴다 |
| `joinType` | `GENERAL` \| `SIMPLIFIED` \| null | 1종(일반가입) / 2종(간편가입) |
| `surrenderType` | `STANDARD` \| `HALF` \| null | 표준형 / 해약환급금 50%지급형 |
| `simulationSupported` | boolean | 보험 시뮬레이션을 쓸 수 있는 상품인가 |

- `joinType`·`surrenderType`은 **종신 4종(4008300·4008400·4008500·4008600)만** 값이 있다. 나머지는 null.
- `category`는 공공 API에 없는 값이라 `seed/reference_seed.sql`이 채운다.
  이 시드를 넣지 않은 DB에서는 전부 null이고, `category`로 거르면 빈 목록이 나온다.
- 찜 목록(`GET /api/me/wishlist`)의 `product`도 같은 모양이라 같은 필드가 실린다.

## 2. 상품 상세 `GET /api/products/{code}`

위 네 필드에 더해 버튼 노출 여부 두 개가 추가됐다.

| 필드 | 뜻 | 지금 값 |
|---|---|---|
| `simulationSupported` | [보험 시뮬레이션 해보기] 버튼 | 종신 4종만 true |
| `surrenderExampleAvailable` | 상품요약서의 해약환급금 예시표 데이터가 있는가 | 종신 4종·당뇨안심 true, 만기형 4종 false |
| `summaryAvailable` | 검수를 마친 약관 요약이 있는가 | 지금은 전부 false (요약이 초안 상태) → `docs/product-summary.md` |

`surrenderExampleAvailable`이 true면 `GET /api/products/{code}/surrender-examples`로 예시표를 받는다 → `docs/surrender-examples.md`

## 3. 시뮬레이션 `GET /api/simulator/estimate`

비워 두던 칸 두 개를 채우고, 시점마다 설명 문장을 추가했다.

| 필드 | 뜻 |
|---|---|
| `points[].standard.netCost`, `points[].halfSurrender.netCost` | 실제 부담 = 낸 돈 − 해약 시 받는 돈. **음수면 낸 돈보다 많이 받는다.** 금액을 모르면 null |
| `points[].betterIfSurrender` | 그 시점에 해약하면 부담이 작은 쪽: `STANDARD` \| `HALF` \| `SAME`. 금액을 모르면 null |
| `points[].description` | 화면에 그대로 보여 줄 설명 문장. 항상 있다 |

### 설명 문장은 AI가 쓰지 않는다

서버가 계산한 숫자를 정해진 틀에 끼워 넣는다. 그래서 문장 속 숫자는 같은 응답의 숫자와 항상 같다.
화면에서는 "AI 설명"이 아니라 **"설명"** 으로 표시한다.

| 경우 (`surrender.basis`) | 문장 |
|---|---|
| `EXAMPLE_EXACT` (공시 예시와 같은 조건) | "10년 후 해약하면 표준형은 낸 돈보다 390,220원 적게 돌려받아요. 50%지급형은 낸 돈보다 1,093,310원 적게 돌려받아요." |
| 〃 두 유형 모두 환급금 0 | "1년 후 해약하면 두 유형 모두 돌려받는 돈이 없어요." |
| 〃 낸 돈보다 많이 받음 | "30년 후 해약하면 표준형은 낸 돈보다 132,200원 많이 돌려받아요. 50%지급형은 …" |
| `REFERENCE_RATE` (30년납이지만 나이·금액이 다름) | "예시 조건에서는 10년 후 해약하면 표준형은 낸 돈의 82.1%, 50%지급형은 45.0%를 돌려받아요. 내 조건의 실제 금액은 달라요." |
| `NOT_AVAILABLE` (30년납이 아님) | "이 조건에 맞는 해약환급금 공시 예시가 없어요. 1년 후까지 내는 돈은 표준형 …원, 50%지급형 …원이에요." |

`REFERENCE_RATE`에서 환급률을 내 납입액에 곱해 금액으로 바꾸지 않는다. 환급률은 나이·가입금액에 따라 달라서
곱한 값이 실제 금액처럼 보이면 안 되기 때문이다. 그래서 이 경우 `netCost`·`betterIfSurrender`도 null이다.

### 예시 조건(1종·남 40세·1,000만 원·30년납)에서의 값

| 시점 | 표준형 `netCost` | 50%지급형 `netCost` | `betterIfSurrender` |
|---|---|---|---|
| 1년 | 218,280 | 198,960 | HALF |
| 10년 | 390,220 | 1,093,310 | STANDARD |
| 30년(납입 완료) | −132,200 | −711,800 | HALF |

납입기간 중에는 50%지급형의 환급금이 절반이라 표준형이 유리하고, 납입을 마치면 환급금이 같아져
보험료를 덜 낸 50%지급형이 유리해진다. 해약하지 않으면 두 유형의 사망보험금은 같다.

## 4. 테스트

- `ProductFieldsIntegrationTest` — 상품군 필터, 종신 4종 유형, 상세의 버튼 여부
- `SimulatorApiIntegrationTest` — 실제 부담·유리한 유형·설명 문장 (위 표의 값)
