# 장부 대사

`LedgerReconciliationService.reconcile(throughDate)`는 기준일까지의 납부·지급 완료 기록과
ledger를 비교해 `ReconciliationResult`를 반환하는 내부 서비스이다. HTTP API는 추가하지 않는다.
원본·ledger를 자동 수정하거나 누락된 입출금을 자동 생성하지 않는다. 새 마이그레이션도 없다.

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
이전에 완료된 날짜는 유지된다. 실패 결과는 예외에만 담으며 DB 이력으로 별도 저장하지 않는다.
main의 청구·자동이체·실효·만기 단계와 함께 연결되어 있다. 한 단계라도 없으면 날짜 이동을 거부한다.

호출자의 JPA 변경을 flush한 후 한 SQL 스냅샷에서 입출금 양쪽을 읽는다.
다른 트랜잭션의 미완료 변경은 검사하지 않는다. 이 스냅샷 이후의 쓰기를 금지하는 잠금은 아니다.
날짜 이동과 일반 납부·지급 API의 동시 실행 정책은 별도 합의가 필요하다.
매일 기준일까지 전체 비교하므로 데이터가 커지면 실행 시간 측정 후 범위·인덱스를 검토해야 한다.

## 검증

```bash
./gradlew test --tests 'kr.tave.minicore.ledger.LedgerReconciliationIntegrationTest'
```

독립 PostgreSQL에서 정상·누락, 입출금 양쪽의 금액·계약·날짜·상태 불일치,
기준일 경계·미래 제외, 하루 업무 실패 시 날짜·납부 롤백과 재시도를 검증한다.
불일치 테스트만 테스트 DB 소유자 권한으로 트리거를 잠시 우회하며 테스트 롤백이 DDL도 복원한다.
운영 DB나 기존 V 마이그레이션은 변경하지 않는다.
