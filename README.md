# 미니 보험 코어 — 상품 데이터 영역 (F1)

공공데이터포털 우체국보험 API 3종(약관 / 보장내용 / 1회 보험료계산)을 PostgreSQL에 적재하고,
적재된 데이터를 읽는 상품 조회·보험료 계산 API를 제공한다.
서비스 코드는 공공 API를 직접 호출하지 않고 이 DB만 조회한다.

## 1. 사전 준비

- **JDK 17 이상** (`java -version`)
- **Docker Desktop** 실행 중일 것 (DB 기동과 `./gradlew test` 모두 필요)

## 2. 처음 클론했을 때

```bash
cp .env.example .env          # 직접 적재할 때만 DATA_GO_KR_SERVICE_KEY(Decoding 키) 입력
docker compose up -d          # PostgreSQL 기동 → Flyway 컨테이너가 마이그레이션 적용 후 종료(정상)
docker compose logs flyway    # "Successfully applied ..." 확인
```

접속: `localhost:5432` / DB `insurance` / 계정 `insurance` / 비밀번호 `insurance` (기본값)

## 3. 데이터 넣기

### A. seed 복원 (기본 — API 키 불필요, CI도 이 방식)

```bash
docker compose exec -T postgres psql -U insurance -d insurance -v ON_ERROR_STOP=1 -f - < seed/product_seed.sql
docker compose exec -T postgres psql -U insurance -d insurance -v ON_ERROR_STOP=1 -f - < seed/reference_seed.sql  # product_seed 다음에 (product FK)
docker compose exec -T postgres psql -U insurance -d insurance -v ON_ERROR_STOP=1 -f - < seed/summary_seed.sql    # reference_seed 다음에 (policy_clause FK). 다시 실행해도 됨
```

- 빈 테이블에만 복원할 것 (중복 복원 시 PK 충돌로 멈추는 것이 정상)
- 완전 초기화 후 재시도: `docker compose down -v && docker compose up -d` (**로컬 데이터 전부 삭제** 주의)
- 복원 결과: product 9 / product_version 9 / premium_rate 6,456 / coverage 28 (하나로OK 8종 + 당뇨안심, 2026-11-28 적재본)
- reference_seed 복원 결과: disclosed_rate 90 / loan_rate_spread 1 / surrender_example_set 5 / surrender_example 44 / policy_clause 16 / sum_insured_limit 2
- summary_seed 복원 결과: product_summary 4 (전부 DRAFT) / product_summary_section 20 / product_summary_section_clause 28

### B. 직접 적재 (선택 — API 키 필요, 일일 호출 한도 주의)

```bash
./gradlew bootRun                              # product가 비어 있으면 적재. 적재 후에도 서버는 계속 실행됨 → Ctrl+C로 종료
./gradlew bootRun --args='--ingest.force=true' # 강제 재적재 (행 수는 그대로여야 함 = 멱등)
```

마지막에 `[적재 리포트]`가 출력되고 같은 내용이 `ingest_log.message`에 남는다.

서버가 떠 있으면 직원이 `POST /api/admin/ingest`로 다시 적재하고 `GET /api/admin/ingest/logs`로 결과를 볼 수 있다 → `docs/ingest-admin.md`

적재가 `HTTP connect timed out`으로 멈추면 네트워크의 IPv4/IPv6 경로 문제일 수 있다. Java는 IPv4를 먼저 쓰고 curl은 자동으로 다른 쪽을 시도해서, curl은 되는데 앱만 실패하는 경우가 있다 (2026-11-28, 특정 와이파이에서 IPv4만 막힘).
```bash
curl -4 -s -o /dev/null -m 15 -w "IPv4 %{http_code}\n" https://apis.data.go.kr/1721301/KrpostInsuranceTermsView/InsuranceTerms   # 000이면 IPv4 막힘
JAVA_TOOL_OPTIONS="-Djava.net.preferIPv6Addresses=true" ./gradlew bootRun --args='--ingest.force=true'
```
1회 적재 호출 수: 적재 대상 상품명(`ingest.product-queries`)마다 약관 1 + 보험료 142(나이 0~70 × 성별 2) + 보장 1 ≈ **144회**. 상품명 2개(하나로·당뇨안심)면 약 288회.

```
API 원문 ─▶ raw_api_response (호출마다 저장)
        └▶ 파싱 ─▶ 전처리 ─▶ 매핑·검증(IngestPlanner) ─▶ 한 트랜잭션 upsert(IngestWriter)
                                       └ 실패 시 DB 변경 없음, ingest_log = FAILED
```

## 4. 테스트

```bash
./gradlew test    # 단위 36 + 통합 22 = 58개 (Docker Desktop 필수)
```

| 테스트 | 내용 |
|---|---|
| `NormalizerTest` | 금액·기간·날짜 변환, 관찰되지 않은 형식 거부 |
| `ApiResponseParserTest` | 실제 응답 3종, item 1개/0개, XML·오류 코드 |
| `CoverageMergerTest` | 납입면제 각주가 사망보험금 조건과 분리되는지 (실제 응답) |
| `IngestPlannerTest` | 매핑·제외·중복·누락·버전 검증, 165,350원 |
| `InsuranceAgeTest` | 보험나이 (약관 제23조② 예시·경계값·윤년) |
| `PremiumCalculatorTest` | 월 보험료 정수 계산, 단위 배수 검증 |
| `IngestServiceIntegrationTest` | Testcontainers PostgreSQL에서 전체 적재 2회 → 행 수 동일, 실패 시 롤백 + 원문 보관 |
| `SanityCheckIntegrationTest` | seed(product + reference) 복원 후 `checks/` 검증 5종이 위반 0행인지 |
| `ProductApiIntegrationTest` | seed 위에서 API 3개: 목록·상세·quote 정상/멱등/버전 고정 + 실패 응답 코드 |
| `JwtProviderTest` | 토큰 발급·검증, 만료·다른 키·내용 변조 거부, 짧은 서명 키 기동 실패 |
| `AuthApiIntegrationTest` | 회원가입(BCrypt 저장·중복 409·형식 400) → 로그인 → 내 정보, 401·403, 직원 계정 자동 생성, 상품 조회 공개 |
| `MeApiIntegrationTest` | 마이페이지: 내 정보, 이메일 변경(새 이메일로 로그인·400·409), 비밀번호 변경, 알림 동의 일시 |
| `WishlistApiIntegrationTest` | 찜: 두 번 추가 1행, 동시 8번 1행, 없는 상품 404, 해제 204, 페이지 형식·판매 전 상품 |
| `SavedRecommendationApiIntegrationTest` | 추천 저장: 입력 조건·ruleVersion·순위 저장, 계산은 건강 정보 없이, health 있으면 400(계산 안 부름), savable=false 409, 두 번 저장 2건, 내 것만 목록·상세(남의 것 404), 400·401 |
| `HealthSavePolicyTest` · `SavedRecommendationServiceUnavailableTest` | 건강 정보 저장 판단(전부 NOT_PROVIDED 설정), 추천 계산 미연결 시 503 |
| `RecommendationServiceTest` · `RecommendationContractTest` | 추천 입력·업무 날짜 검증, 건강정보 사용·저장 정책, 엔진 미구현 503, N5 어댑터 조건부 연결 및 DTO 계약 |
| `RuleBasedRecommendationEngineTest` · `RecommendationApiIntegrationTest` | 규칙 v0.1 순위·예산 경계, 실제 남녀 요율·최장 납입기간·80세 만기, 건강정보 오류 로그 보호, 실제 추천 저장 연동 |
| `ContractApplyIntegrationTest` | seed 위에서 보험료 계산 → 가입: 계약·이력·1회차 청구서 함께 저장, 80세납 플랜 저장, 보험료 불일치 409(저장 없음), 400·401·403 |
| `InsuranceFlowIntegrationTest` | 실제 회원가입·로그인 → 보험료 조회·가입·첫 납부 → 월말 자동이체·날짜 이동 → 장부 검사. 중복 요청·납입 합계·불일치 0건 검증 ([실행·범위](docs/insurance-flow-test.md)) |
| `NonpaymentLapseFlowIntegrationTest` | 첫 납부·자동이체 OFF → 미납·유예 마감·다음 날 실효. 미납분 입금 없음·실효 후 청구 중단·중복 실효 방지·장부 검사 0건 검증 ([실행·범위](docs/nonpayment-lapse-test.md)) |
| `EstimateEngineComparisonIntegrationTest` | 표준형·50%형 10년납의 1·3·5·7·10년 예상 납입액·잔여액과 실제 청구서·ledger 대조. 주년 경계·월말·완납 후 추가 청구 방지 ([실행·기준](docs/estimate-engine-comparison.md)) |
| `ContractQueryIntegrationTest` | 내 계약만 목록, 상세 스냅샷·다음 청구서, 청구서·이력 순서, 남의 계약 404, 직원 조회, 401 |
| `PremiumScheduleTest` | 납입기일(말일 계약 포함)·유예 마감(다다음 달 말일)·실효일 |
| `PaymentApiIntegrationTest` | 1회차 납부 → 계약 성립 + 장부, 이중 납부 409, 남의 청구서 404, 마감·회차 순서 409, 마지막 회차 납입완료, 자동이체 설정 |
| `ContractDailyStepsIntegrationTest` | 청구서 발행(중복 없음·말일), 자동이체 납부, 미납 → 실효(유예 마감 다음 날), 1회차 미납 불성립, 하루씩 돌린 실효일 = 예상 실효일 |

### 맥(Apple Silicon)에서 통합 테스트가 Docker를 못 찾을 때

- 증상: `ContainerFetchException` ← `Could not find a valid Docker environment`
- 원인: **Docker Engine 29부터 구형 Docker API(v1.32) 호출을 400으로 거부**한다.
  Spring Boot 3.5.6이 관리하는 Testcontainers 1.21.3이 v1.32로 호출해서 실패한다.
- 해결: `build.gradle`의 `ext['testcontainers.version'] = '1.21.4'` (이미 적용됨).
  그래도 실패하면 ① Docker Desktop이 실행 중인지, ② `docker version`의 Server 응답이 나오는지 확인.

## 5. 상식 검증 (checks/)

적재된 요율이 보험 원리에 맞는지 확인하는 SQL. 전처리 실수·컬럼 밀림을 잡는 장치다.
SELECT만 사용하므로 읽기 전용 계정으로 그대로 실행 가능. **결과 0행 = 통과**
(위반이 있으면 위반 행을, 비교 쌍이 아예 없으면 `NO_PAIRS` 행을 반환한다).

```bash
docker compose exec -T postgres psql -U insurance -d insurance -f - < checks/01_refund50_lt_standard.sql
```

| 파일 | 검증 | 결과 |
|---|---|---|
| `00_product_class.sql` | 형/종 분류 규칙 정의 (상품명 파싱 — 01~03의 CTE와 동일해야 함) | — |
| `01_refund50_lt_standard.sql` | 해약환급금50%형 < 표준형 | 쌍 2,676 / 위반 0 |
| `02_simplified_gt_general.sql` | 2종(간편가입) > 1종(일반가입) | 쌍 2,460 / 위반 0 |
| `03_longer_pay_term_cheaper.sql` | 납입기간 길수록 월 보험료 감소 | 쌍 9,516 / 위반 0 |
| `04_surrender_half_rule.sql` | 해약환급금 예시표가 약관 50% 규칙을 지키는지 (납입 중 50%형 = 표준형의 50%, 10원 이하 차이 허용 / 납입 완료 후 동일) | 쌍 18 / 위반 0 |
| `05_example_premium_matches_rate.sql` | 상품요약서 예시 보험료 = API로 적재한 요율표 보험료 (공시 문서와 API 데이터 일치) | 상품 4 / 위반 0 |

결과 기준: 01~03은 2026-11-06 적재본(premium_rate 5,352행), 04~05는 2026-11-23 reference_seed

위반이 나오면 데이터를 고치지 말고 그대로 보고할 것 (실제 상품 특성일 수 있음 → 약관 확인 대상).

## 6. 상품 API (F1 조회 — 비로그인 공개)

앱 기동: `./gradlew bootRun` (DB 필요). Swagger UI: **http://localhost:8080/swagger-ui/index.html**

| Method | Endpoint | 내용 |
|---|---|---|
| GET | `/api/products` | 오늘(업무 날짜) 유효 버전이 있는 상품 목록. `subscribable`로 1단계 가입 가능 구분. `?category=WHOLE_LIFE\|DISEASE`로 상품군만 조회, 항목에 상품군·가입 종류·환급금 유형 → `docs/product-fields.md` |
| GET | `/api/products/{code}` | 상세: 버전, 기준단위금액, 가입금액 범위, 성별 가입나이 범위, 납입 플랜(`payTermPlans`), 보장 문단, 버튼 노출 여부(`simulationSupported` 등) |
| GET | `/api/products/{code}/quote` | 보험료 계산. 파라미터: `birthDate`(YYYY-MM-DD), `sex`(M\|W), `insureTermCode`, `amount`(원), 그리고 **`payTermYears` 또는 `payTermPlan` 중 정확히 하나** (`FIXED_YEARS_<년수>` \| `TO_AGE_<나이>`, 예: `TO_AGE_80`) |
| GET | `/api/products/{code}/surrender-examples` | 상품요약서의 해약환급금 예시표 (공시값 그대로). 없으면 404 `SURRENDER_EXAMPLE_NOT_FOUND` → `docs/surrender-examples.md` |
| GET | `/api/products/{code}/summary` | 약관 요약. **검수 완료본만** 내려주고 없으면 404 `SUMMARY_NOT_FOUND` (지금은 전부 초안이라 404) → `docs/product-summary.md` |
| POST | `/api/admin/ingest` | 직원 전용. 상품 데이터 적재 시작 (바로 202, 실행 중이면 409 `INGEST_ALREADY_RUNNING`) → `docs/ingest-admin.md` |
| GET | `/api/admin/ingest/logs` | 직원 전용. 적재 이력 (최신순, 페이지) |
| GET | `/api/admin/customers` | 직원 전용. 고객 목록 (이름·이메일 검색, 계약 상태별 건수, 진행 중 청구 수) → `docs/admin-customers.md` |
| GET | `/api/admin/customers/{customerId}` | 직원 전용. 고객 상세 (계약·청구 전체). 없으면 404 `CUSTOMER_NOT_FOUND` |
| GET | `/api/admin/customers/{customerId}/ledger` | 직원 전용. 고객 장부 (계약별 대사 + 입금·출금 기록) |
| GET | `/api/products/compare` | 상품 2~3개를 같은 조건으로 비교. 조건에 안 맞는 상품은 그 열만 `available: false` → `docs/product-compare.md` |
| GET | `/api/policy-clauses` | 로그인 필요. 청구 응답의 `eventCodes`로 약관 조항 조회 → `docs/policy-clause.md` |

### 납입 플랜 (payTermPlans)

요율표의 납입기간 DISTINCT(종신 기준 56개)를 그대로 주는 대신, 요율표에서 유도한 플랜으로 묶어 준다:
`FIXED_YEARS`(10/15/20/30년납) + `TO_AGE`(toAge 80). 각 플랜에 성별별 가입 가능 보험나이 범위 포함.

- **"80세납"은 원본 표기가 아니다.** 원본 `PYMT_TRM_S10`은 `"N년"`(과 타 상품군의 `"전기납"`)뿐이고,
  one-off 납입년수들이 전부 **N = 80 − 가입나이** 관계를 만족해 `TO_AGE(80)`으로 유도한 것이다
  (유도 로직·안전장치: `PayTermPlanAssembler`. 만기 나이가 하나로 수렴하지 않으면 묶지 않음).
- quote에서 `payTermPlan=TO_AGE_80`을 보내면 서버가 `80 − 보험나이`로 납입년수를 변환한다.
  보험나이 80세 이상이면 요율 조회 전에 `RATE_NOT_FOUND`.

- 업무 날짜는 `system_clock.business_date` 기준 (`ClockService`). `LocalDate.now()`를 쓰지 않는다.
- 가입 처리(BE B)는 같은 `QuoteService`를 호출해 `versionId`·`monthlyPremium`·`insuranceAge`를
  계약에 그대로 고정한다 → **`docs/quote-contract.md`** 참고.

### 오류 응답

형식: `{ "code": "RATE_NOT_FOUND", "message": "..." }`

| HTTP | code | 언제 |
|---|---|---|
| 401 | `UNAUTHORIZED` | 로그인이 필요한 주소에 토큰 없음·만료·위조 |
| 401 | `INVALID_CREDENTIALS` | 로그인 시 이메일 또는 비밀번호가 틀림 (둘을 구분하지 않음) |
| 403 | `FORBIDDEN` | 고객이 직원 전용 주소(`/api/admin/**`) 호출 |
| 400 | `CURRENT_PASSWORD_MISMATCH` | 이메일·비밀번호 변경 시 현재 비밀번호가 틀림 |
| 409 | `EMAIL_ALREADY_EXISTS` | 이미 가입된 이메일 (대소문자 무시) |
| 404 | `BILL_NOT_FOUND` | 없는 청구서·남의 청구서 |
| 409 | `BILL_ALREADY_PAID` | 이미 낸 청구서를 다시 납부 |
| 409 | `BILL_NOT_PAYABLE` | 앞 회차 미납·납부 마감 지남·계약 상태 때문에 낼 수 없음 |
| 409 | `QUOTE_CHANGED` | 가입 신청 시 화면에서 본 상품 버전·월 보험료가 서버 재계산 결과와 다름 |
| 400 | `VALIDATION_ERROR` | 필수값 누락, 날짜·형식 오류 |
| 409 | `CLOCK_ADVANCE_CONFLICT` | 날짜 이동의 기준일·목표 날짜와 현재 업무 날짜가 맞지 않음 |
| 409 | `RECONCILIATION_FAILED` | 날짜 이동 중 장부 검사 불일치. details에 failedDate·stoppedAt·runId 포함 |
| 500 | `DAILY_WORK_FAILED` | 날짜 이동 중 업무 단계 오류. details에 실패 날짜와 마지막 완료 날짜 포함 |
| 404 | `BATCH_RUN_NOT_FOUND` | 하루 처리 날짜·시도 이력이 없음 |
| 409 | `BATCH_RETRY_NOT_ALLOWED` | 실패한 다음 업무 날짜가 아닌 재시도 |
| 400 | `AMOUNT_NOT_UNIT_MULTIPLE` | 가입금액이 기준단위금액(1,000만 원) 배수가 아님 |
| 400 | `AMOUNT_OUT_OF_RANGE` | 가입금액이 설정 범위(1,000만~1억) 밖 |
| 400 | `BIRTH_DATE_IN_FUTURE` | 생년월일이 계약일 이후 |
| 404 | `PRODUCT_NOT_FOUND` | 상품코드 없음 |
| 404 | `CONTRACT_NOT_FOUND` | 계약 없음 또는 내 계약이 아님 |
| 409 | `NO_EFFECTIVE_VERSION` | 오늘 유효한 상품 버전 없음 |
| 409 | `PRODUCT_NOT_SUBSCRIBABLE` | 1단계 가입 불가 상품 (비종신 4종) |
| 409 | `RATE_NOT_FOUND` | 요율표에 조합 없음 (메시지에 나이 범위 힌트 포함) |
| 400 | `HEALTH_INFO_NOT_SAVABLE` | 추천 저장 요청에 건강 정보(health)가 있음. 계산 전에 거절 → `docs/recommendation-save.md` |
| 409 | `RECOMMENDATION_NOT_SAVABLE` | 서버가 다시 계산한 추천 결과가 저장 불가(savable=false) |
| 404 | `RECOMMENDATION_NOT_FOUND` | 저장한 추천 없음 또는 남의 추천 |
| 503 | `RECOMMENDATION_UNAVAILABLE` | 추천 계산 엔진이 등록되지 않아 계산·저장할 수 없음 |
| 409 | `INVALID_CONTRACT_STATUS` | 지금 계약 상태에서 할 수 없는 변경 (예: 실효 계약을 납입면제로) → `docs/contract-status.md` |

### 단순화 (코드 주석과 동일 — 해소되면 양쪽 모두 갱신)

| 항목 | 1단계 처리 | 상태 |
|---|---|---|
| 고액계약 할인 | 미반영, 정비례 (`PremiumCalculator` 한 곳) | 기준·비율은 사업방법서 영역. **확인 필요** |
| 납입주기 | 월납 가정 | 요율 API에 납입주기 필드 없음. **확인 필요** |
| 가입금액 단위 | 1,000만 원 배수만 허용 | 원 단위 반올림 규정이 약관에 없어 입력에서 차단 (우리 결정) |
| 가입금액 범위 | 1,000만~1억 (`quote.amount-*-units` 설정) | 사업방법서 미확인. **확인 필요** |
| 가입 가능 상품 | 종신 4종 (`product.subscribable-codes` 설정) | 비종신은 플러스보험기간 산출방법서 없이 구현 불가 (약관 제20조④, 안건 2) |
| 가입나이 범위 | 요율표 존재 여부로 판단 | 약관에 최저·최고 나이 없음 |
| 보험나이 | 약관 제23조② 산식 | 확정. 안건 5에서 추인 예정 |
| ClockService | 임시 JDBC 구현 (`clock/`) | BE D가 확정하면 교체 |

## 로그인 API

JWT 방식. 로그인 응답의 `accessToken`을 요청마다 `Authorization: Bearer {accessToken}` 헤더로 보낸다.
Swagger에서는 오른쪽 위 **Authorize** 버튼에 토큰을 붙여 넣는다. 자세한 규칙·사용법은 **`docs/auth.md`**.

| Method | Endpoint | 로그인 | 내용 |
|---|---|---|---|
| POST | `/api/auth/signup` | 불필요 | 고객 회원가입 (email, password, name, birthDate, sex) → 201 |
| POST | `/api/auth/login` | 불필요 | 로그인 → `accessToken`, `expiresIn`(초), `user` |
| POST | `/api/auth/logout` | 필요 | 204. 서버 저장 정보가 없어 프론트가 토큰을 지우면 끝 |
| GET | `/api/me` | 필요 | 내 정보 (마이페이지) |
| PATCH | `/api/me/email` · `/api/me/password` · `/api/me/notifications` | 필요 | 이메일·비밀번호 변경, 이메일 알림 동의 |
| GET · PUT · DELETE | `/api/me/wishlist`, `/api/me/wishlist/{productCode}` | 필요 | 찜 목록·추가(이미 있어도 200)·해제(없어도 204) |
| POST · GET | `/api/me/recommendations`, `/api/me/recommendations/{id}` | 필요 | 추천 저장(건강 정보 없이 다시 계산, 201)·목록·상세 → `docs/recommendation-save.md` |
| POST | `/api/recommendations` | 불필요 | 추천 계산 v0.1. 상위 3개·이유·계산 기준, DB 저장 없음 → `docs/recommendation-calculation.md` |

- 공개 주소: 회원가입·로그인, `GET /api/products/**`, `GET /api/simulator/**`, `POST /api/recommendations`, Swagger, `/actuator/health`. 직원 전용: `/api/admin/**`. 그 외는 로그인 필요
- 공개 경로는 HTTP 메서드별로 구분한다. 추천 저장(`/api/me/recommendations`)과 찜은 로그인 필요하다.
- `GET /api/simulator/estimate`와 공개 `POST /api/recommendations`가 구현되어 있다. 추천은 [규칙 v0.1과 최소 가입금액·최장 납입기간](docs/recommendation-calculation.md)으로 계산하며, DB 저장 없이 상위 3개와 실제 계산 조건을 반환한다.
- 직원 계정은 앱 기동 시 2개 자동 생성: `admin@doublecheck.local` / `admin1234!`(`ADMIN_EMAIL`·`ADMIN_PASSWORD`), `reviewer@doublecheck.local` / `reviewer1234!`(`ADMIN2_EMAIL`·`ADMIN2_PASSWORD`)

## 계약 API (가입 신청·조회)

| Method | Endpoint | 로그인 | 내용 |
|---|---|---|---|
| POST | `/api/contracts` | 고객 | 보험료 계산 결과(`expectedVersionId`·`expectedMonthlyPremium`)와 함께 신청 → 청약(PENDING) 계약 + 1회차 청구서. 201 |
| GET | `/api/contracts` | 고객 | 내 계약 목록 (상품명, 상태, 납입 회차 `paidInstallments / totalInstallments`) |
| GET | `/api/contracts/{id}` | 고객·직원 | 상세: 가입 시점 스냅샷 + 현재 상태 + 다음에 낼 청구서(`nextBill`) |
| GET | `/api/contracts/{id}/bills` | 고객·직원 | 청구서 전체 (1회차부터) |
| GET | `/api/contracts/{id}/history` | 고객·직원 | 상태 이력 (오래된 순) |
| GET | `/api/contracts/{id}/surrender-estimate` | 고객·직원 | 지금·나중에 해약하면 얼마인지 (읽기 전용, 공시 예시 기준) → `docs/surrender-estimate.md` |
| PATCH | `/api/contracts/{id}/auto-debit` | 고객 | 자동이체 켜기/끄기 `{ "enabled": true }` |
| POST | `/api/bills/{billId}/pay` | 고객 | 보험료 납부. 1회차면 계약 성립, 마지막 회차면 납입완료. 장부 입금 기록 |

고객은 자기 계약만 본다. 남의 계약은 있어도 404 `CONTRACT_NOT_FOUND`. 직원은 모든 계약 조회 가능.
납부 규칙·매일 작업 단계(청구서 발행·자동이체·실효·불성립)는 **`docs/contract-payment.md`**.

생년월일·성별은 회원 정보를 쓰고, 서버가 보험료를 다시 계산해 화면 값과 다르면 409 `QUOTE_CHANGED`.
1회차를 낸 날이 계약일 = 보장 시작일. 자세한 건 **`docs/contract-api.md`**.

## 시스템 날짜 API

`GET /api/admin/clock`은 직원(ADMIN)만 DB의 업무 날짜를 `{ "businessDate": "YYYY-MM-DD" }`로 조회한다.
미인증 요청은 401, 고객 토큰은 403이다. 조회는 날짜를 변경하지 않으며 응답 캐시를 방지한다.
고객용 `GET /api/clock`은 제거했다. FE는 고객 화면에서 해당 경로를 호출하지 않는다.
고객이 선택하는 미래 시점은 예상 계산 기준이며 공용 업무 날짜와 다르다.
자세한 내용은 [직원용 시스템 날짜 API](docs/clock-api.md)를 참고한다.

`POST /api/admin/clock/advance`는 ADMIN이 `{ "from": "2026-12-14", "days": 3 }`으로 요청한다.
days(1~366) 또는 months(1~12) 중 하나를 받고 `{ from, to, counts }`를 반환한다.
재전송은 최초 from을 유지해 같은 목표 날짜까지 진행하며, 현재 날짜에 기간을 다시 더하지 않는다.
하루씩 실제 업무를 처리하고 장부 검사 실패는 409와 runId로 확인한다. 고객 예상 계산과는 별도이다.
성공 응답의 counts는 해당 기간 실제 완료 건수이며 실패 응답의 batchRunId는 하루 처리 이력 id이다.

## 하루 처리 이력·재시도

| Method | Endpoint | 권한 | 설명 |
|---|---|---|---|
| GET | `/api/admin/batch/runs` | 직원 | 기간별 성공·실패 시도와 단계별 결과 |
| GET | `/api/admin/batch/runs/{date}/items` | 직원 | 최신 또는 runId로 선택한 시도의 건별 항목. step 필터 지원 |
| POST | `/api/admin/batch/runs/{date}/retry` | 직원 | 실패한 다음 날짜만 재시도. 성공한 날짜는 재처리하지 않음 |

성공은 당일과 함께 저장하고 실패는 롤백과 별도로 남긴다. 실패 항목은 ROLLED_BACK으로 구분한다.
V13은 아직 팀 번호 배정 전 초안이다. 최초 배포 전에 확정한다.
스키마·응답·재시도 범위는 [하루 처리 이력](docs/daily-work-history.md)을 참고한다.

## 하루 업무 처리

`DailyWorkService.advanceTo(targetDate)`는 날짜를 하루씩 이동하면서 청구서 발행 → 자동이체 →
미납·실효 → 만기 → 장부 대사를 순서대로 호출하는 기본 구조이다.
날짜 변경과 하루 업무를 함께 커밋하며 실패한 날짜는 롤백한다. 동시 날짜 이동은 DB 행 잠금으로 조정한다.
실제 단계 구현은 별도 작업이며, 미구현 단계가 있으면 날짜 이동을 거부한다.
아직 외부 날짜 변경 API는 제공하지 않는다. 연결 방법과 트랜잭션 규칙은
[하루 업무 처리](docs/daily-work.md)를 참고한다.

## 루트 경로

로컬 또는 배포 서버의 루트 주소(`/`)에 접속하면 HTTP 302로 `/swagger-ui/index.html`로 이동한다.
리다이렉트는 `GET /`에만 적용하며 상품 API 및 `/actuator/health` 경로는 변경하지 않는다.
Render Health Check Path는 루트가 아닌 `/actuator/health`로 유지한다.
추후 인증 모듈 도입 시 `/`, `/swagger-ui/**`, `/v3/api-docs/**`의 공개 접근을 허용해야 한다.

## 서버·DB 상태 확인

`GET /actuator/health`는 로그인 없이 서버와 DB 연결 상태를 확인한다.
정상이면 HTTP 200과 `{"status":"UP"}`, DB 연결 실패이면 HTTP 503과 `{"status":"DOWN"}`을 반환한다.
DB 주소나 오류 상세는 공개하지 않는다. Render의 Health Check Path에 `/actuator/health`를 지정한다.
설정과 검증 방법은 [헬스 체크 API](docs/health-api.md)를 참고한다.

## ledger

V9는 보험료 입금·보험금 출금 ledger와 DB 보호 규칙을 추가한다.
원본 완료 상태·계약·금액·거래 날짜 일치, 중복 기록 금지, 수정·삭제 금지를 DB에서 검사한다.
`LedgerService`는 청구서·지급건 ID로 원본을 조회해 기록하며, 중복 요청에는 기존 기록을 반환한다.
호출자의 트랜잭션이 필수이며, 원본의 완료 처리와 ledger 기록을 함께 커밋·롤백한다.
별도 HTTP API는 없다. 테스트용 TRUNCATE는 허용한다. 실행 계정 권한 및 서비스 연동 기준은
[ledger 스키마](docs/ledger-schema.md)를 참고한다.

`LedgerReconciliationService.reconcile(throughDate)`는 기준일까지의 원본과 ledger를 비교한다.
누락 및 계약·금액·날짜·상태·종류 불일치를 반환하며 자동 수정하지 않는다.
하루 업무 처리의 마지막 단계에서는 이상 발견 시 해당 날짜 전체를 롤백한다.
검사 결과는 V11 `reconciliation_run`·`reconciliation_issue`에 저장하며, 실패 기록은 롤백과 별도로 남는다.

| Method | Endpoint | 권한 | 설명 |
|---|---|---|---|
| GET | `/api/admin/reconciliation` | 직원 | 최신 검사 결과 요약 (입금·출금 합, 잔액, 불일치 건수, 항목별 통과 여부) |
| POST | `/api/admin/reconciliation/run` | 직원 | 현재 업무 날짜 기준 수동 검사. 장부는 수정하지 않음 |
| GET | `/api/admin/reconciliation/runs` | 직원 | 검사 실행 이력 (DAILY·MANUAL) |
| GET | `/api/admin/reconciliation/runs/{runId}/mismatches` | 직원 | 해당 검사의 불일치 목록 (기대값·실제값) |
| GET | `/api/admin/reconciliation/contracts` | 직원 | 계약별 납입 완료 청구서 합 vs ledger 입금 합 (`onlyMismatch=true`) |

범위와 연동 방식은 [장부 대사](docs/ledger-reconciliation.md)를 참고한다.

## 7. 마이그레이션

| 파일 | 내용 |
|---|---|
| `V1__product_schema.sql` | product, product_version, premium_rate, coverage, ingest_log, raw_api_response |
| `V2__system_clock.sql` | system_clock (1행, 앞으로만 이동) |
| `V3__coverage_paragraph.sql` | coverage를 문단 단위로 변경 (source_line_no, is_note) |
| `V9__ledger_schema.sql` | ledger 및 원본 일치·중복·수정·삭제 방지 규칙 |
| `V11__reconciliation_result.sql` | 장부 검사 실행 기록(reconciliation_run)·불일치 상세(reconciliation_issue) |
| `V13__daily_work_history.sql` | 하루 처리 시도·단계·항목 이력 (초안 번호, 배포 전 확정) |
| `V14__recommendation_saved.sql` | 저장한 추천(recommendation_result: 입력 조건·규칙 버전)·순위(recommendation_item). 건강 정보 컬럼 없음 |

**이미 적용된 V 파일은 수정하지 않는다.** 바꾸려면 새 V 파일을 추가한다 (체크섬 불일치로 기동 실패).

## 8. 확정된 도메인 사실

| 사실 | 근거 / 반영 |
|---|---|
| 가입나이: 1종 15~70세, 2종 **남 20~66세 / 여 20~70세** (성별로 상한이 다름) | 0~80세 전체 호출 원문 + 요율표 성별 집계. 0~14세 응답 0건, 71~80세엔 다른 상품군(4102901 등)만 응답 |
| `insure_term_code`: `99`=종신, 그 외 = **만기까지 남은 연수** (가입나이 + 코드 = 90 또는 100, 전 행 성립) | 5,352행 전수 검증. "60/70" 고정이 아니라 나이마다 달라짐 |
| 납입기간은 5개 플랜: 10/15/20/30년납 + 80세납. 단 **"80세납"은 원본 표기가 아니라 "N년 = 80 − 가입나이" 관계로 유도한 라벨** (원본 값은 "N년"뿐, 우리 8종에 전기납 없음) | 원본 5,352행 = 적재 5,352행 1:1 확인(중복 키 0). 납입 종료 나이 ≤ 80이 전 상품 성립 |
| 2종 남성 55~66세는 80세납(TO_AGE_80) 불가 — 플랜별 범위도 성별로 다름 | 요율표 집계 (2종 M의 TO_AGE_80 범위 20~54세, W는 20~70세) |
| `전기납`은 하나로OK보험 8종엔 없음 (`is_full_term_pay` 전부 false) | 다른 상품군(4102901)에만 존재, 범위 제외됨 |
| coverage 20문단 = 종신 4종×2 + 비종신 4종×3 | 비종신에만 `플러스사망보험금` 문단 추가 |
| 보험료 상식 관계(50%<표준, 2종>1종, 납입기간↑→월보험료↓) 위반 0건 | `checks/` 참조 |
| 약관코드 = "'P'+상품코드 앞 6자리" 규칙 **틀림** (4008300 → 실제 `P400083`) | 약관 URL의 `p` 값을 그대로 사용 |
| 보장 API 납입면제 문구는 급부명 없이 `*` 각주로 옴 | 문단 단위 저장, `is_note` 표시 (V3) |
| 보장 API는 페이지 분할, `totalCount`가 페이지 크기와 같게 옴 | 덜 찬 페이지가 나올 때까지 반복 |
| 보험료 API `CTRT_DVSN_NM`(주계약 등) | 주계약만 적재 |

## 9. 확인 필요 (팀 논의 / 약관 원문 대상)

| 항목 | 현재 처리 |
|---|---|
| `system_clock` 초기값이 UTC 기준 날짜로 들어감 (KST 새벽에 마이그레이션하면 전날짜) | 현상 보고만. 업무 날짜 기준(KST 여부)은 팀 확정 필요 |
| **플러스보험기간 / 플러스사망보험금**의 의미 | API 문구는 "플러스보험기간 중 사망하였을 때"뿐 → 약관 원문 확인 필요 |
| **가정:** 보험료 API에 적용기간이 없음 | 적재 시점(system_clock) 기준 유효 버전의 요율로 저장 |
| 약관 URL의 `d` 파라미터 | 조회일로 보임. 원본 그대로 저장 |

설정에서 API 파라미터 이름은 `"[GDS_NM]"`처럼 대괄호로 감싼다. 대괄호가 없으면 Spring이 `_`를 지운다.
