# 청구·지급 조회 (BE C)

소유: BE C. 코드는 `kr.tave.minicore.claim.query` (`ClaimQueryService`, `ClaimQueryRepository`, `ClaimViews`). 이슈 #70.
접수는 `docs/claim-intake.md`, 심사는 `docs/claim-review.md`, 지급은 `docs/payout-execute.md`.

## API

| 번호 | 메서드 | 주소 | 누가 | 화면 |
| --- | --- | --- | --- | --- |
| 2 | GET | `/api/claims` | 고객 | ④ 보험금 청구 |
| 5 | GET | `/api/admin/claims?status=&type=` | 직원 | ⑤ 청구 심사 |
| 6 | GET | `/api/admin/claims/{id}` | 직원 | ⑤ 청구 심사 |
| 15 | GET | `/api/admin/contracts?q=` | 직원 | ⑤-1 사망 보험금 접수 |
| 16 | GET | `/api/admin/payouts?status=` | 직원 | ⑥ 지급 |

- 목록 공통: `?page=0&size=20`, 응답 `{ items, page, size, total }`. `size` 1~100 (계약 찾기만 1~20), 범위 밖은 400 `VALIDATION_ERROR`
- 정렬 고정: 최신 순(id 내림차순) → 같은 요청이면 같은 결과
- 필터 생략 = 전체. 없는 값(`status=NOPE`)은 400

## 설계

| 정한 것 | 이유 |
| --- | --- |
| 목록은 JPA가 아니라 SQL(JdbcTemplate) | 피보험자 이름·상품명·서류 수를 JOIN 한 번으로 가져옴. 엔티티로 만들면 줄마다 추가 조회(N+1) |
| 쓰기(접수·심사·지급)와 읽기 패키지 분리 | 조회 코드가 상태를 바꿀 일이 없게. 서비스는 `@Transactional(readOnly = true)` |
| 내 청구 목록은 `contract.user_id = 로그인 사용자` 조건 | 남의 청구는 목록에 아예 안 나옴 |
| 고객에게 거절 사유 코드만, 직원 메모는 안 줌 | 메모는 직원 내부 기록 |
| 상세의 자동 점검 = 승인과 같은 코드 | 사실 수집 `ClaimFactsCollector` + 판정 `ClaimEligibility.checkApproval`을 승인과 함께 씀 → 화면 결과와 승인 결과가 어긋나지 않음 |
| 계약 찾기 2글자 이상, 한 페이지 최대 20건 | 한 글자 검색으로 전체 고객 목록이 나가지 않게 |
| 검색어의 `%` `_` 는 글자 그대로 | `q=%%` 로 전체 고객이 나오지 않게 LIKE 특수문자 escape |
| 상세의 서류는 정보만 (PDF 내용 없음) | PDF는 별도 테이블(`claim_document_content`). 열람 API로 따로 받음 |

## 응답 예시

### 2. 내 청구 목록

```json
{ "items": [ { "claimId": 31, "contractId": 7, "contractNo": "C-000007", "productShortName": "(무)하나로표준1종종신",
               "type": "DISABILITY", "status": "REJECTED", "accidentDate": "2026-05-20", "receivedOn": "2026-07-01",
               "decidedOn": "2026-07-02", "rejectReason": "DISABILITY_RATE_UNDER_50", "documentCount": 2 } ],
  "page": 0, "size": 20, "total": 1 }
```

### 5. 직원 청구 목록 한 줄

```json
{ "claimId": 31, "contractId": 7, "contractNo": "C-000007", "insuredName": "김고객", "productShortName": "(무)하나로표준1종종신",
  "type": "DISABILITY", "status": "REVIEWING", "claimantName": "김고객", "claimantRelation": "SELF",
  "intakeChannel": "CUSTOMER", "accidentDate": "2026-05-20", "receivedOn": "2026-07-01", "documentCount": 2 }
```

### 6. 청구 상세

```json
{
  "claim": { "claimId": 31, "type": "DISABILITY", "status": "REVIEWING", "accidentDate": "2026-05-20",
             "accidentDescription": "작업 중 손목 절단", "claimantName": "김고객", "claimantRelation": "SELF",
             "intakeChannel": "CUSTOMER", "receivedOn": "2026-07-01", "decidedOn": null, "rejectReason": null, "rejectMemo": null },
  "contract": { "contractId": 7, "contractNo": "C-000007", "insuredName": "김고객", "productCode": "4008400",
                "productShortName": "(무)하나로표준1종종신", "versionId": 1, "insuredAmount": 10000000, "monthlyPremium": 18190,
                "payTermYears": 30, "contractDate": "2026-03-15", "status": "ACTIVE", "statusOnAccidentDate": "ACTIVE",
                "beneficiaryName": "이수익", "beneficiaryRelation": "SPOUSE" },
  "checkedOn": "2026-07-01",
  "checks": [
    { "check": "COVERED_ON_ACCIDENT_DATE", "passed": true,  "message": null, "rejectReason": null },
    { "check": "AFTER_CONTRACT_START",     "passed": true,  "message": null, "rejectReason": null },
    { "check": "WITHIN_PAY_TERM",          "passed": true,  "message": null, "rejectReason": null },
    { "check": "DISABILITY_RATE_50",       "passed": false, "message": "장해지급률이 50% 미만입니다", "rejectReason": "DISABILITY_RATE_UNDER_50" },
    { "check": "NOT_DUPLICATE",            "passed": true,  "message": null, "rejectReason": null }
  ],
  "assessments": [ { "assessmentId": 3, "disabilityRate": 40, "basis": "별표3 8.팔", "reason": "진단서 기준", "assessedBy": 2, "assessedOn": "2026-07-01" } ],
  "history": [ { "fromStatus": null, "toStatus": "RECEIVED", "actorId": 1, "reason": "장해 청구 접수 (고객)", "occurredOn": "2026-07-01" },
               { "fromStatus": "RECEIVED", "toStatus": "REVIEWING", "actorId": 2, "reason": "심사 시작", "occurredOn": "2026-07-01" } ],
  "documents": [ { "documentId": 5, "docType": "DIAGNOSIS", "fileName": "diagnosis.pdf", "sizeBytes": 1024, "uploadedBy": 1,
                   "uploadedAt": "2026-12-31T03:00:00Z", "verified": false, "verifiedBy": null, "verifiedAt": null } ],
  "payout": null
}
```

- `checks`: 종류별 대상 점검만. 사망 = 1·2·5·6, 장해 = 1·2·3·4·6 (노션 명세 「자동 점검 6가지」 대상 칸)
- `checks`는 **지금 승인하면 나올 결과**(`checkedOn` 기준). 판정을 새로 넣거나 다른 청구가 생기면 바뀜. 실패 항목의 `rejectReason`은 거절 화면 기본값으로 사용
- `payout`: 사망 승인 후에만 있음

### 15. 계약 찾기 한 줄

```json
{ "contractId": 7, "contractNo": "C-000007", "insuredName": "김고객", "insuredBirthDate": "1986-10-01",
  "productCode": "4008400", "productShortName": "(무)하나로표준1종종신", "status": "ACTIVE", "contractDate": "2026-03-15",
  "insuredAmount": 10000000, "beneficiaryName": "이수익", "beneficiaryRelation": "SPOUSE", "hasActiveDeathClaim": false }
```

- `q`가 계약번호와 정확히 같거나(대소문자 무시) 피보험자 이름에 포함되면 나옴
- `hasActiveDeathClaim=true`면 이미 사망 청구 진행 중 → 접수해도 409 (화면에서 미리 안내)

### 16. 지급 목록 한 줄

```json
{ "payoutId": 5, "claimId": 40, "contractId": 7, "contractNo": "C-000007", "insuredName": "김고객",
  "claimantName": "이수익", "claimantRelation": "SPOUSE", "amount": 10000000, "status": "PENDING",
  "approvedOn": "2026-07-01", "paidOn": null }
```

## 테스트

`ClaimQueryIntegrationTest` (Testcontainers PostgreSQL)

- 내 청구 목록: 내 것만, 거절 사유 포함·메모 제외, 다른 고객은 0건, 페이지 범위 400
- 직원 목록: 상태·종류 필터, 피보험자 이름·서류 수, 고객 토큰 403, 없는 상태 값 400
- 상세: 장해 판정 40 → 점검 4만 실패, 사망 대상 점검 4개 모두 통과 → 실제 승인도 통과, 수익자 불일치 미리 표시, 없는 청구 404
- 계약 찾기: 계약번호(소문자)·이름 일부, 사망 청구 진행 표시, 1글자 400, `%%` 0건, size 21 400, 고객 403
- 지급 목록: PENDING 필터, PAID 목록에는 없음
