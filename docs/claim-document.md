# 청구 서류 (BE C)

소유: BE C. 코드는 `ClaimDocumentService`, `ClaimController`(고객), `AdminClaimDocumentController`(직원). 이슈 #72.
조회 API는 `docs/claim-query.md`. 업로드(API 3·12)는 다음 이슈.

## API

| 번호 | 메서드 | 주소 | 누가 | 화면 |
| --- | --- | --- | --- | --- |
| 4 | GET | `/api/claims/{claimId}/documents` | 고객 | ④ 보험금 청구 |
| 13 | GET | `/api/admin/claims/{claimId}/documents/{documentId}` | 직원 | ⑤ 청구 심사 |
| 14 | PATCH | `/api/admin/claims/{claimId}/documents/{documentId}` | 직원 | ⑤ 청구 심사 |

- 서류 종류(`docType`): `CLAIM_FORM` 청구서 · `DIAGNOSIS` 장해진단서(장해만) · `DEATH_CERTIFICATE` 사망진단서(사망만) · `ID_CARD` 신분증
- 종류별 1개 (DB `UNIQUE(claim_id, doc_type)`)
- 직원 청구 상세(API 6)의 `documents`에도 같은 정보가 나옴

## 설계

| 정한 것 | 이유 |
| --- | --- |
| 남의 청구 서류 목록은 403이 아니라 404 `CLAIM_NOT_FOUND` | 403이면 "그 번호의 청구가 있다"는 사실이 드러남. 청구 번호를 바꿔 가며 찔러 보는 것(IDOR) 방지 |
| 서류는 경로의 청구에 속한 것만 (`findByIdAndClaimId`) | 청구 id와 서류 id를 따로 믿으면, 다른 청구의 서류 id를 넣어 열 수 있음 → 404 `DOCUMENT_NOT_FOUND` |
| 고객 응답에는 확인 여부만, 직원 계정 id·시각은 뺌 | 직원 내부 정보. 직원 응답(`DocumentResponse`)과 고객 응답(`DocumentResponse.Mine`)을 따로 둠 |
| PDF는 `inline` + `filename*=UTF-8''…` | 브라우저에서 바로 열림. 한글 파일 이름은 RFC 5987 인코딩(따옴표·줄바꿈으로 헤더를 깨는 것도 막음) |
| `X-Content-Type-Options: nosniff` | 브라우저가 내용을 보고 HTML로 바꿔 실행하지 않게 |
| `Cache-Control: no-store` | 진단서·신분증이 브라우저·프록시 캐시에 남지 않게 |
| Content-Type은 저장값이 아니라 PDF로 고정 | 업로드 때 PDF만 받음. 저장값을 그대로 쓰면 잘못 들어간 값이 응답 형식이 됨 |
| 확인한 직원·시각은 서버가 기록 | 요청 본문에 받으면 다른 직원 이름으로 기록할 수 있음. 해제하면 둘 다 지움 (DB 제약 `is_verified = (verified_by, verified_at 있음)`) |
| 승인·거절 뒤에는 확인 체크 변경 409 `INVALID_CLAIM_STATUS` | 결정의 근거였던 서류 상태가 나중에 바뀌면 기록이 안 맞음. 접수·심사 중(`RECEIVED`, `REVIEWING`)만 가능 |
| 목록 조회는 서류 내용(BYTEA)을 읽지 않음 | 내용은 `claim_document_content`에 따로 있어, 열람할 때만 읽음 |
| 업로드 크기 초과(413)는 code `DOCUMENT_INVALID` | multipart 한도 10MB(요청 11MB)를 넘으면 스프링이 413을 냄. 상태는 그대로, code만 서류 오류로 통일 |

## 오류

| HTTP | code | 언제 |
| --- | --- | --- |
| 404 | `CLAIM_NOT_FOUND` | 없는 청구 또는 남의 청구 |
| 404 | `DOCUMENT_NOT_FOUND` | 없는 서류 또는 다른 청구의 서류 |
| 409 | `INVALID_CLAIM_STATUS` | 결정된 청구의 서류 확인 체크 변경 |
| 400 | `VALIDATION_ERROR` | 확인 체크 요청에 `verified` 없음 |
| 413 | `DOCUMENT_INVALID` | 업로드 파일 10MB 초과 |
| 403 | `FORBIDDEN` | 고객이 직원 주소 호출 |

## 응답 예시

API 4 (고객)

```json
[
  { "documentId": 12, "docType": "CLAIM_FORM", "fileName": "청구서.pdf", "sizeBytes": 183021,
    "uploadedAt": "2026-12-31T01:10:00Z", "verified": false }
]
```

API 14 요청 `{ "verified": true }` → 응답 (직원)

```json
{ "documentId": 12, "claimId": 5, "docType": "CLAIM_FORM", "fileName": "청구서.pdf", "sizeBytes": 183021,
  "uploadedBy": 3, "uploadedAt": "2026-12-31T01:10:00Z",
  "verified": true, "verifiedBy": 7, "verifiedAt": "2026-12-31T02:00:00Z" }
```

API 13 응답 헤더

```
Content-Type: application/pdf
Content-Disposition: inline; filename="=?UTF-8?Q?...?="; filename*=UTF-8''%EC%A7%84%EB%8B%A8%EC%84%9C.pdf
X-Content-Type-Options: nosniff
Cache-Control: no-store
```

## 테스트

`ClaimDocumentIntegrationTest` (Testcontainers)

| 테스트 | 확인 |
| --- | --- |
| 내_서류_목록은_내_청구만_남의_청구는_404 | 종류 순, 직원 id 없음, 남의 청구·없는 청구 404 |
| PDF_열람_원본과_보안_헤더 | 원본 바이트, inline·UTF-8 파일 이름·nosniff·no-store, 고객 403 |
| 다른_청구의_서류는_404 | 다른 청구 경로 → `DOCUMENT_NOT_FOUND`, 없는 청구 → `CLAIM_NOT_FOUND` |
| 확인_체크와_해제 | 체크 시 직원·시각 기록, 해제 시 삭제, `verified` 없으면 400 |
| 결정된_청구는_확인_체크_409 | 거절 후 변경 409, DB 값 그대로 |

`GlobalExceptionHandlerTest.업로드_크기_초과는_413_DOCUMENT_INVALID` (단위)
