# 고객 관리 API (직원)

> 담당 BE A · 통합안 v0.5의 `/api/admin/customers` 3개 · 화면 ⑨ 고객 관리 · DB 변경 없음

## 배경
직원이 고객 한 명의 계약·청구·돈의 흐름을 한 곳에서 본다. **읽기 전용**이라 이 API로는 아무것도 바뀌지 않는다.
모두 직원만 부를 수 있다 (비로그인 401, 고객 403). 직원 계정은 고객으로 조회되지 않는다.

## 1. 고객 목록 `GET /api/admin/customers?q=&page=0&size=20`
최근 가입 순. `q`는 이름 또는 이메일의 일부 (없으면 전체, 대소문자 무시). `size`는 1~100.

| 필드 | 뜻 |
|---|---|
| `customerId`, `name`, `email`, `birthDate`, `emailOptIn` | 기본 정보. 생년월일은 같은 이름 구분용 |
| `joinedAt` | 회원가입 시각 (실제 시각. 시스템 날짜가 아님) |
| `contractCount`, `contractsByStatus` | 계약 수와 상태별 건수. 예 `{"ACTIVE": 2, "LAPSED": 1}`. 0건인 상태는 빠진다 |
| `openClaimCount` | 끝나지 않은 청구 수 (`RECEIVED`, `REVIEWING`, `APPROVED`) |

## 2. 고객 상세 `GET /api/admin/customers/{customerId}`
`{ customer, contracts, claims }`. 계약과 청구는 최신순 전체 (페이지 없음).

- `contracts[]`: 상품·상태·가입금액·월 보험료·계약일 + `paidInstallments`(낸 회차) / `totalInstallments`(전체 회차) / `overdueInstallments`(미납 회차)
- `claims[]`: 종류·상태·날짜 + `payoutAmount`, `payoutStatus`, `paidOn` (지급건이 없으면 null)
- 더 자세한 청구 내용은 `GET /api/admin/claims/{claimId}`

## 3. 고객 장부 `GET /api/admin/customers/{customerId}/ledger?page=0&size=20`

```json
{ "customerId": 12, "throughDate": "2027-02-03",
  "premiumInTotal": 100000, "claimOutTotal": 50000000, "matched": true,
  "contracts": [ { "contractId": 7, "contractNo": "C-000007",
                   "paidBillTotal": 100000, "premiumInTotal": 100000,
                   "paidPayoutTotal": 50000000, "claimOutTotal": 50000000, "matched": true } ],
  "entries": { "items": [ { "ledgerId": 31, "contractId": 7, "contractNo": "C-000007", "type": "CLAIM_OUT",
                            "amount": 50000000, "occurredOn": "2027-02-03", "installmentNo": null, "claimId": 4 } ],
               "page": 0, "size": 20, "total": 3 } }
```

- **계약별 대사**(두 기록이 맞는지 맞춰 보는 것): 납부 완료 청구서 합 ↔ 장부 입금 합, 지급 완료 보험금 합 ↔ 장부 출금 합
- `matched`는 저장된 검사 결과가 아니라 **조회할 때 계산**한 값이다
- `type`이 `PREMIUM_IN`(보험료 입금)이면 `installmentNo`, `CLAIM_OUT`(보험금 출금)이면 `claimId`가 있다
- `page`, `size`는 `entries`에만 적용된다

## 오류
404 `CUSTOMER_NOT_FOUND` (없는 고객, 직원 계정 id) · 400 `VALIDATION_ERROR` (page·size 범위)

## 정합성 규칙과 한계
- 응답 하나를 여러 쿼리로 만들기 때문에 `REPEATABLE_READ`로 **같은 시점**의 데이터만 읽는다. 조회 도중 납부가 끝나도 불일치로 잘못 보이지 않는다.
- 여기 대사는 계약별 **합계** 비교다. 건별 검사(중복·날짜·계약 불일치)는 장부 검사 API(`/api/admin/reconciliation`)가 한다.
- 비밀번호 해시는 SQL에서부터 읽지 않는다.
- 직원의 고객 정보 조회 기록은 남기지 않는다 (단순화. 실제 금융 서비스라면 접근 기록이 필요하다).
