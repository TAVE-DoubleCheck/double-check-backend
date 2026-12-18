# 추천 계산 v0.1

## 범위

로그인 없이 `POST /api/recommendations`로 상위 3개를 계산한다.
DB 저장·시계 이동·AI 호출은 없으며 캐시는 no-store이다.
QuoteService.estimate()는 main에 병합된 PR #58을 사용한다.
실제 가입에서는 quote()를 계속 사용한다.

## 호출

```java
RecommendationResult recommend(RecommendationRequest request)
```

- 서비스: `recommendation.service.RecommendationService`
- DTO: `recommendation.api.RecommendationRequest`, `RecommendationResult`
- 계산 경계: `recommendation.service.RecommendationEngine`
- N5 어댑터: `recommendation.service.RecommendationCalculatorAdapter`

기존 N5의 `RecommendationCalculator`와 `Sex`, `Purpose`, `KeepPlan`, `HealthInfo`를 재사용한다.
N5 저장 코드와 테이블·기존 마이그레이션은 변경하지 않는다.

## 입력

| 필드 | 규칙 |
|---|---|
| birthDate | 필수. `ClockService.today()` 업무 날짜 이후이면 거절 |
| sex | 필수. M / W |
| budgetWon | 필수. 양수 long, 원 단위 |
| purpose | 필수. DEATH / DIABETES / UNKNOWN |
| keepPlan | 필수. KEEP_TO_END / MAY_CANCEL / UNKNOWN |
| health | 선택. 기존 HealthInfo 사용 |

서비스에서 직접 검증하므로 HTTP 외부 호출과 N5 내부 호출에 같은 규칙을 적용한다.
오류에는 요청 값이나 건강정보를 포함하지 않는다. 요청·결과의 toString은 내용을 숨긴다.
전용 JSON 파서가 문자열·소수 예산, 숫자 enum, 알 수 없는 필드·중복 필드·잘못된 날짜를 거절한다.
추천 전용 예외 핸들러로 파싱 오류 원문이 공통 로그에 전달되지 않게 한다.
운영 프록시·APM에서도 요청 본문 수집은 켜지 않는다.

## 결과

`ruleVersion`, `healthInfoUsed`, `savable`, `items`, `excluded`, `notices`를 제공한다.
items는 rank, productCode, monthlyPremium, reasonCodes, reasonTexts, aiExplanation, basis이다.
basis는 versionId, insuranceAge, amount, payTermYears, insureTermCode, maturityAge,
fullTermPay, businessDate이며 실제 계산한 가입 조건을 표시한다.
현재 AI 호출은 없으며 엔진 구현 시 aiExplanation은 null로 만든다.
건강정보 원문은 결과에 포함하지 않는다. 요청마다 계산하고 저장하지 않는 계약이다.

healthInfoUsed는 YES 또는 NO 응답이 하나라도 있으면 true이다.
savable은 기존 `HealthSavePolicy`를 사용한다. 기본 설정에서는 health가 있으면 저장 불가이다.
모두 NOT_PROVIDED인 경우 healthInfoUsed=false여도 기본 savable=false이며,
기존 설정 `recommendation.save.allow-all-not-provided-health=true`에서만 허용한다.
따라서 savable을 단순히 !healthInfoUsed로 계산하지 않는다.

## N5 연결

1. 실제 규칙 엔진 RuleBasedRecommendationEngine이 등록된다. 엔진을 제거하면 503이다.
2. 엔진이 있을 때 N5용 어댑터 빈을 등록한다.
3. RecommendationEngine 구현 빈이 추가되면 설정에서 어댑터를 등록한다.
4. 기존 RecommendationCalculator 빈이 있으면 덮어쓰지 않는다.
5. N5는 원래대로 건강정보를 먼저 검사한 뒤 health=null로 계산 서비스를 호출한다.
6. 어댑터는 요청과 결과만 변환하며, 계산·저장·건강정보 판단을 중복 구현하지 않는다.

엔진 구현체는 입력으로 받은 조건을 조회·계산만 하며, DB 저장이나 요청·결과 로그 출력을 하지 않는다.
데이터 부족 경고에는 상품코드·오류 코드만 남기고 나이·성별·건강정보는 넣지 않는다.
규칙 버전·추천 항목·제외 상품·안내 문구를 Calculation으로 반환한다.
서비스가 요청과 기존 정책으로 건강정보 사용 여부·저장 가능 여부를 결정한다.

## 확정 계산 조건

지민의 확인 답변을 v0.1로 적용한다.

| 대상 | 가입금액 | 납입기간 | 보험기간 |
|---|---|---|---|
| 4008300·4008400·4008500·4008600 | 1,000만 원 | 해당 나이·성별의 10·15·20·30년 중 최장. 80세납 제외 | 종신(99) |
| 4007200 당뇨안심 | 500만 원 | 해당 나이·성별·80세 만기 요율 중 최장. 치환된 전기납 포함 | 코드=문자열(80−보험나이) |

유효 버전의 상품·성별 요율이 0행이면 EXCLUDED_DATA_UNAVAILABLE로 구분하고 상품코드만 경고 로그에 남긴다.
요율은 있지만 해당 나이·기간 조합이 하나도 없으면 EXCLUDED_AGE이다.
30년납이 없으면 20·15·10년 순으로 선택한다. 월 보험료가 예산과 같으면 포함, 초과하면 EXCLUDED_BUDGET이다.
고정된 계산 조건이 금액·요율 데이터 때문에 거절되면 나이 오류로 바꾸지 않고 데이터 부족으로 구분한다.
당뇨안심 500만 원 계산에는 상품 시드 외 sum_insured_limit 기준 데이터도 필요하다.

## 추천 규칙

규칙 버전은 v0.1이다. 목적·가입 방식·해약 유형의 일치 개수 → 월 보험료 낮은 순 → 상품코드 순으로 정렬한다.

- 사망 목적은 종신, 당뇨 목적은 당뇨안심에 일치 1개를 부여한다. UNKNOWN은 가산하지 않는다.
- 종신만: 병력 YES면 간편가입, 그 외 일반가입에 일치 1개를 부여한다.
- 종신만: KEEP_TO_END면 50%형, MAY_CANCEL이면 표준형에 일치 1개를 부여한다. UNKNOWN은 가산하지 않는다.
- 모든 적격 후보에서 상위 3개를 반환한다. 목적이 다르다고 후보를 제외하지 않는다.
- 가족력은 가입 판정·순위·상위 3개 구성을 바꾸지 않는다. 적격 당뇨안심은 notices에 추가 관심 보장·월 보험료로 안내한다.
- 당뇨안심에는 기존 진단 시 가입 대상이 아닐 수 있다는 안내를 제공한다.
- 추천 이유 문장은 항상 채우고 AI 설명은 null이다. 서비스 정책·공시 예시 조건의 한계를 notices에 표시한다.
- 빈 추천도 200이며 excluded와 notices로 나이·예산·데이터 부족을 구분한다.

N5는 기존 포트·테이블을 유지한다. 계산 basis·AI 설명은 현재 저장 항목에 포함되지 않는다.

## 검증

- 규칙 조합·예산 경계·동점 정렬·병력·가족력 단위 테스트
- 실제 product_seed의 남녀 요율·최장 기간·당뇨안심 500만 및 80세 만기 통합 테스트
- 공개 API·건강정보 비저장·오류 로그 미노출·엄격한 JSON 검증
- 실제 N5 재계산 저장 연동

DA 독립 기대값은 자료 수령 후 대조한다. 현재 테스트를 DA 검증으로 표현하지 않는다.

이번 작업은 새 Flyway 파일을 추가하지 않는다.
