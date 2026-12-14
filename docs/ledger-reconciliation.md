# 장부 대사

`LedgerReconciliationService.reconcile(throughDate)`는 기준일까지의 납부·지급 완료 기록과
ledger를 비교해 `ReconciliationResult`를 반환하는 내부 서비스이다.
원본·ledger를 자동 수정하거나 누락된 입출금을 자동 생성하지 않는다.
결과에는 기준일까지의 ledger 입금(PREMIUM_IN)·출금(CLAIM_OUT) 합계도 포함한다.

## 검사 범위

- 원본의 paid_on 또는 ledger의 occurred_on이 기준일 이하인 건을 포함한다. 기준일 당일도 검사한다.
- 둘 다 미래 날짜인 건은 제외한다. 납부·지급 전이고 ledger도 없는 건도 제외한다.
- PAID 원본에 ledger가 없으면 MISSING_ENTRY이다. 과거 날짜의 누락도 매번 검사한다.
- ledger의 계약·금액·날짜·종류, 원본의 PAID 상태와 존재 여부도 검사한다.
- 한 기록에 여러 문제가 있으면 각각 반환한다. 예: 미완료 상태 + paid_on 없음은 STATUS_MISMATCH와 DATE_MISMATCH이다.

`ReconciliationIssue`는 문제 종류, 원본 종류·ID, ledger ID, 원본과 ledger의 계약·금액·날짜,
원본 상태와 ledger 종류를 제공한다. 누락된 쪽의 값은 null이다. 결과 목록은 수정 불가능하다.
`isBalanced()`가 true이면 이상이 없다. 단독 조회는 이상이 있어도 결과를 반환한다.

V9 제약·트리거 때문에 정상 운영에서 금액·계약·날짜 불일치는 차단된다.
실제 주요 검출 대상은 ledger 없이 완료된 원본이다. 불일치 검사는 기존 데이터나
관리자 작업 등으로 방어 규칙이 우회된 경우도 확인하기 위한 것이다.
이 검사는 현재 저장된 기록을 업무 날짜로 제한하는 것이며 과거 DB 상태 복원이나 미래 예상 계산은 아니다.

## 하루 업무 처리와 연결

`LedgerReconciliationStep`이 RECONCILIATION 단계로 등록되어 마지막에 실행된다.
호출자의 트랜잭션이 필수이며, 이상이 있으면 결과를 담은 `ReconciliationException`을 발생시킨다.
DailyWorkService는 이를 DailyWorkException의 cause로 전달하고 해당 날짜를 전체 롤백한다.
이전에 완료된 날짜는 유지된다. 실패한 날의 검사 기록은 아래 규칙에 따라 롤백과 별도로 저장된다.
main의 청구·자동이체·실효·만기 단계와 함께 연결되어 있다. 한 단계라도 없으면 날짜 이동을 거부한다.

호출자의 JPA 변경을 flush한 후 한 SQL 스냅샷에서 입출금 양쪽을 읽는다.
다른 트랜잭션의 미완료 변경은 검사하지 않는다. 이 스냅샷 이후의 쓰기를 금지하는 잠금은 아니다.
날짜 이동과 일반 납부·지급 API의 동시 실행 정책은 별도 합의가 필요하다.
매일 기준일까지 전체 비교하므로 데이터가 커지면 실행 시간 측정 후 범위·인덱스를 검토해야 한다.

## 결과 저장 (V11)

| 테이블 | 내용 |
|---|---|
| `reconciliation_run` | 검사 1회: 기준일, DAILY/MANUAL, BALANCED/MISMATCH, 불일치 건수, 입금·출금 합, 실행 직원, 실행 시각 |
| `reconciliation_issue` | 불일치 1건: 문제 종류, 원본 종류·ID, ledger ID, 원본·ledger의 계약·금액·날짜, 원본 상태, ledger 종류 |

- **성공(BALANCED)**: 하루 업무 트랜잭션 안에서 저장한다. 하루 업무가 커밋되지 않으면 기록도 남지 않는다.
- **실패(MISMATCH)**: `ReconciliationRunRecorder.recordIndependently`가 별도 트랜잭션(REQUIRES_NEW)으로 먼저 커밋한 뒤
  `ReconciliationException(result, runId)`을 던진다. 하루 업무가 롤백돼도 실패 기록은 남는다.
- **수동 실행(MANUAL)**: 현재 업무 날짜 기준으로 검사하고 실행 직원 id와 함께 저장한다. 불일치가 있어도 오류 없이 결과를 반환한다.
- 불일치는 원본 FK 없이 값을 복사해 보관한다. 원본이 나중에 바뀌어도 당시 비교값이 남는다.
  `executed_by`도 이력 보존을 위해 users FK를 두지 않는다.
- 하루 업무가 날짜마다 1건을 남기므로 장기간 날짜 이동 시 기록이 날짜 수만큼 쌓인다.

## 직원용 API

모두 ADMIN 전용이며 목록은 `?page=0&size=20` (size 1~100), 응답은 `{ items, page, size, total }`이다.

| Method | Endpoint | 설명 |
|---|---|---|
| GET | `/api/admin/reconciliation` | 최신 검사 요약. `checks`에 7개 검사 항목의 통과 여부·건수를 항상 모두 포함. 기록이 없으면 404 `RECONCILIATION_RUN_NOT_FOUND` |
| POST | `/api/admin/reconciliation/run` | 수동 검사 실행 후 요약 반환. 장부·원본은 수정하지 않고 검사 기록만 추가 |
| GET | `/api/admin/reconciliation/runs` | 검사 이력 최신순 |
| GET | `/api/admin/reconciliation/runs/{runId}/mismatches` | 불일치 목록. `expected` = 원본 기대값(상태는 원본 상태), `actual` = ledger 실제값(상태는 ledger 종류). 없는 runId는 404 |
| GET | `/api/admin/reconciliation/contracts` | 현재 업무 날짜까지 계약별 PAID 청구서 합과 ledger 입금 합 비교. 저장하지 않고 조회 시 계산. `onlyMismatch=true`면 차이가 있는 계약만 |

`POST /api/admin/clock/advance`는 장부 검사 실패 시 409 RECONCILIATION_FAILED를 반환하며,
details에 failedDate·stoppedAt·runId를 포함한다. 해당 runId로 불일치를 조회할 수 있다.

## 검증

```bash
./gradlew test --tests 'kr.tave.minicore.ledger.LedgerReconciliationIntegrationTest'
./gradlew test --tests 'kr.tave.minicore.ledger.api.ReconciliationApiIntegrationTest'
```

독립 PostgreSQL에서 정상·누락, 입출금 양쪽의 금액·계약·날짜·상태 불일치,
기준일 경계·미래 제외, 하루 업무 실패 시 날짜·납부 롤백과 재시도,
롤백 후에도 실패 기록·불일치 값이 남는지, 성공한 날의 BALANCED 기록을 검증한다.
API 테스트는 수동 실행·최신 요약·이력·불일치 목록·계약별 대사, 404·400, 고객 403을 검증한다.
불일치 테스트만 테스트 DB 소유자 권한으로 트리거를 잠시 우회하며 테스트 롤백이 DDL도 복원한다.
운영 DB나 기존 V 마이그레이션은 변경하지 않는다.
