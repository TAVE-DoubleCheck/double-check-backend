# 청구·지급 결과 이름표 event_code (BE C)

소유: BE C. 코드는 `claim/domain/ClaimEventCode`, `ClaimCheck.eventCode()`, `RejectReason.eventCode()`. 이슈 #40.

## 무엇

- 엔진 결과에 붙이는 이름표. 이름표 1개 = 약관 조항 1개 (`policy_clause.event_code` UNIQUE, V8 + `seed/reference_seed.sql`)
- FE·설명 기능은 이 이름으로 조항을 조회: `SELECT … FROM policy_clause WHERE event_code = 'CONTRACT_LAPSED'` → "약관 제28조①"
- 기존 응답 모양은 그대로 두고 `eventCodes`(문자열 목록) 칸만 추가

## 연결 표

| 결과 | eventCodes | 근거 |
| --- | --- | --- |
| 청구 접수 (API 1·7 응답) | `CLAIM_SUBMITTED` | 제8조① |
| 점검 1 실패 / 거절 `NOT_COVERED` | `CONTRACT_LAPSED` | 제28조① |
| 점검 2 실패 / 거절 `BEFORE_CONTRACT` | `CONTRACT_ACTIVATED` | 제25조① |
| 점검 3·4 실패 / 거절 `AFTER_PAY_TERM`·`DISABILITY_RATE_UNDER_50` | `PREMIUM_WAIVED` | 제4조① |
| 장해 승인 (납입면제) | `PREMIUM_WAIVED` | 제4조① |
| 거절 `EXEMPTION_ARTICLE_5` | `CLAIM_REJECTED_EXEMPTION` | 제5조 |
| 사망 지급 (API 17 응답) | `DEATH_PAID`, `CONTRACT_TERMINATED_BY_DEATH` | 별표1, 제24조 |
| 점검 5(수익자)·6(중복), 사망 승인, 심사 시작 | 빈 목록 | 시드에 근거 조항 없음 / 지급 때 붙음 |

## 어디에 나오나

| 응답 | 위치 |
| --- | --- |
| 접수 201 | `eventCodes` |
| 접수 409 `CLAIM_NOT_ACCEPTABLE` | `details.eventCodes` |
| 승인·거절 200 | `eventCodes` |
| 승인 409 `CLAIM_CHECK_FAILED` | `details.eventCodes` |
| 지급 실행 200 | `eventCodes` |

## 설계

| 정한 것 | 이유 |
| --- | --- |
| 이름은 enum `ClaimEventCode` 한 곳 | 시드 이름이 바뀌면 이 파일만 수정 |
| `ClaimCheck`·`RejectReason` 연결은 default 없는 switch | 점검·사유를 새로 추가하면 컴파일 오류 → 이름표를 빠뜨리지 않음 |
| 점검 실패와 같은 거절 사유는 같은 이름표 | 화면의 "실패 이유"와 "거절 근거"가 같은 조항을 가리키게 (테스트로 고정) |
| 시드 대조 테스트 | `ClaimEventCodeTest` 가 `seed/reference_seed.sql` 을 읽어 코드의 이름표가 전부 있는지 확인. Docker 없이 빌드마다 실행 |
| 근거 조항이 없으면 빈 목록 | 없는 이름표를 만들면 조회해도 결과가 없음 |

## 테스트

- `ClaimEventCodeTest` (단위): 시드에 전부 있음, 점검·거절 사유별 연결, 중복 제거
- `ClaimIntakeIntegrationTest`, `ClaimReviewIntegrationTest`, `PayoutExecuteIntegrationTest`: 응답·details 의 `eventCodes`
