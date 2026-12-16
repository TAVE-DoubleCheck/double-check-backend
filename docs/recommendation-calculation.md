# 추천 계산 기반 구조

## 범위

N4의 요청·응답과 서비스 진입점, N5 연결 구조를 준비한다.
실제 상품 조회·보험료 계산·순위·이유 문장 생성은 아직 구현하지 않는다.
HTTP 컨트롤러와 `POST /api/recommendations` 엔드포인트도 후속 작업이다.
계산 엔진 없이 빈 추천이나 임의 보험료를 반환하지 않는다.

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
향후 HTTP 추가 시 JSON 파싱 오류·요청 본문 로깅에서도 건강정보가 노출되지 않는지 별도 검증해야 한다.

## 결과

`ruleVersion`, `healthInfoUsed`, `savable`, `items`, `excluded`, `notices`를 제공한다.
items는 rank, productCode, monthlyPremium, reasonCodes, reasonTexts, aiExplanation이다.
현재 AI 호출은 없으며 엔진 구현 시 aiExplanation은 null로 만든다.
건강정보 원문은 결과에 포함하지 않는다. 요청마다 계산하고 저장하지 않는 계약이다.

healthInfoUsed는 YES 또는 NO 응답이 하나라도 있으면 true이다.
savable은 기존 `HealthSavePolicy`를 사용한다. 기본 설정에서는 health가 있으면 저장 불가이다.
모두 NOT_PROVIDED인 경우 healthInfoUsed=false여도 기본 savable=false이며,
기존 설정 `recommendation.save.allow-all-not-provided-health=true`에서만 허용한다.
따라서 savable을 단순히 !healthInfoUsed로 계산하지 않는다.

## N5 연결

1. 엔진 빈이 없으면 N4 서비스 호출은 503 RECOMMENDATION_UNAVAILABLE이다.
2. N5용 어댑터 빈도 등록하지 않아 기존 저장 API의 503 동작을 유지한다.
3. RecommendationEngine 구현 빈이 추가되면 설정에서 어댑터를 등록한다.
4. 기존 RecommendationCalculator 빈이 있으면 덮어쓰지 않는다.
5. N5는 원래대로 건강정보를 먼저 검사한 뒤 health=null로 계산 서비스를 호출한다.
6. 어댑터는 요청과 결과만 변환하며, 계산·저장·건강정보 판단을 중복 구현하지 않는다.

엔진 구현체는 입력으로 받은 조건을 조회·계산만 하며, DB 저장이나 로그 출력을 하지 않는다.
규칙 버전·추천 항목·제외 상품·안내 문구를 Calculation으로 반환한다.
서비스가 요청과 기존 정책으로 건강정보 사용 여부·저장 가능 여부를 결정한다.

## 후속 작업

- 지민: 상품별 가입금액·납입기간·보험기간, 기본 납입기간 불가 시 처리 방식, 최종 상품코드·적재 여부 확인
- DA: 규칙 v0 기준 독립 기대값 확보
- 엔진: QuoteService 재사용, 가입 가능·예산 필터, 규칙 v0 순위와 이유 문장 생성
- HTTP: 공개 POST API 추가, 엄격한 JSON 검증과 민감정보 로그 검증
- N5: 실제 엔진 기준 저장 연동 검증

이번 작업은 새 Flyway 파일을 추가하지 않는다.
