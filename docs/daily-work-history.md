# 하루 처리 이력·재시도

## 범위

직원 시연·테스트용 하루 처리의 성공·실패 시도, 단계별 결과, 처리 건을 저장한다.
고객의 예상 시뮬레이션에서는 사용하지 않는다. ADMIN만 조회·재시도할 수 있다.

V13은 팀 번호 배정 전 초안이다. 최초 공용 DB 적용 전에 번호를 확정한다.
이미 적용된 V 파일은 수정하지 않는다.

## 저장 구조

| 테이블 | 내용 |
|---|---|
| daily_work_run | 시도 id, 업무 날짜, 성공·실패, 실패 단계·오류 코드, 장부 검사 id, 시작·종료 시각 |
| daily_work_step | 시도별 다섯 단계의 상태와 항목 수 |
| daily_work_item | 업무 종류, 계약·고객·청구서·ledger id, 금액, 변경 전·후 상태 복사 |

원본 id는 FK로 연결하지 않는다. 실패한 날에 생성된 청구서·ledger는 롤백돼 사라져도 이력은 남는다.
run_id·단계의 내부 FK만 사용한다. 이름·이메일과 원본 예외 메시지는 저장하지 않는다.
날짜당 성공 시도는 DB UNIQUE로 최대 1건이며, 실패 시도는 여러 건 남긴다. 재시도가 기존 이력을 덮어쓰지 않는다.

단계 상태는 SUCCEEDED / FAILED / ROLLED_BACK / SKIPPED이다.
실패한 날의 앞 단계는 ROLLED_BACK, 실패 단계는 FAILED, 뒤 단계는 SKIPPED로 표시한다.
시작 전 오류는 START, 단계 완료 후 저장·커밋 오류는 COMMIT으로 구분한다.

항목은 단계가 반환한 개별 처리 결과를 기록한다. 예외로 끝난 개별 항목의 세부 원본을 추측해 만들지 않는다.
실패 단계와 오류 코드는 실행 이력으로 확인한다. 실패 시도의 항목 outcome은 모두 ROLLED_BACK이다.
이력의 counts는 실제 커밋된 건수라 실패 시도에서는 0이다. steps.itemCount는 롤백된 시도에서 수집한 항목 수도 포함한다.

업무 종류(step 필터): BILL_ISSUE / AUTO_DEBIT / OVERDUE / LAPSE / VOID / MATURITY.
현재 만기는 종신보험 여부만 검사하므로 실제 MATURITY 항목과 matured 건수는 0이다.

## 트랜잭션

1. 기존 system_clock 행 잠금을 얻은 뒤 시도 id와 시작 시각을 확보한다.
2. 메모리에 처리 항목을 모으고 단계별로 JPA 변경을 flush한다.
3. 성공 이력은 당일 업무·날짜와 함께 커밋한다.
4. 단계 실패 이력은 시계 잠금을 유지한 채 REQUIRES_NEW로 별도 커밋하고 당일을 롤백한다.
5. 성공 이력 저장·커밋 오류는 별도 연결로 커밋 여부를 확인한다. 성공 기록이 이미 확정됐으면 완료로 처리하고,
   아니면 실패 기록을 시도한다. 기존 성공 id는 실패로 덮어쓰지 않는다.

id는 시작 순서대로 확보하므로 실패 저장과 동시 재시도의 종료 순서가 달라도 최신 시도가 뒤바뀌지 않는다.
ThreadLocal 추적 상태는 매번 finally에서 제거하며, 단계를 직접 실행하는 기존 호출에서는 수집하지 않는다.
DB 장애로 실패 이력 자체도 저장하지 못하면 원래 오류를 유지하고 서버 로그에 남긴다.
프로세스 강제 종료·재시작 복구, 실행 중(RUNNING) 상태와 heartbeat는 이번 범위 밖이다.

## API

| Method | Endpoint | 설명 |
|---|---|---|
| GET | /api/admin/batch/runs | 기간별 시도 이력. from·to·page·size |
| GET | /api/admin/batch/runs/{date}/items | 해당 날짜의 최신 시도 항목. runId로 과거 시도 선택, step으로 업무 종류 필터 |
| POST | /api/admin/batch/runs/{date}/retry | 실패한 다음 업무 날짜만 하루 재시도 |

목록은 `{ items, page, size, total }`, page=0부터, size=1~100(기본 20)이다.
이력은 시도 id 내림차순이다. 같은 날짜의 실패·성공 시도는 각각 표시한다.
from·to 생략 시 to=현재 업무 날짜+1일, from=to-30일로 실패한 다음 날도 기본 목록에 포함한다.
이력이 없는 목록은 200 빈 목록, 없는 날짜·runId 또는 다른 날짜의 runId 항목 요청은 404 BATCH_RUN_NOT_FOUND이다.
알 수 없는 step·잘못된 날짜·범위·페이지는 400이다.

시도 응답에는 runId, date, status, failedStage, errorCode, reconciliationRunId, counts, steps,
startedAt, finishedAt이 들어간다. 항목에는 원본 id 복사값과 fromStatus·toStatus·outcome이 들어간다.

## 재시도

- 요청 날짜가 현재 업무 날짜+1일이고 실패 이력이 있어야 한다. 하루만 실행한다.
- 성공했던 날짜는 재처리하지 않고 같은 성공 시도 결과를 반환한다. 반복·동시 요청에도 성공은 한 번이다.
- 이력이 없는 날짜는 404, 날짜 건너뛰기·기타 재시도 불가 상태는 409 BATCH_RETRY_NOT_ALLOWED이다.
- 다시 실패하면 새 실패 이력을 남기고 기존 날짜 이동 API와 같은 오류 형식으로 응답한다.
- 긴 날짜 이동 중 멈춘 날을 재시도한 뒤, 나머지 기간은 최초 from·days/months의 날짜 이동 요청으로 이어간다.
- 일반 납부·지급 API와의 동시 처리 정책은 기존과 동일하다. 날짜 이동 요청끼리만 시계 행 잠금으로 조정한다.

오류 details.batchRunId는 하루 처리 시도 id, 기존 details.runId는 장부 검사 id이다. 서로 다른 종류의 id이다.
장부 검사 실패 이력도 기존처럼 별도로 남으며 하루 처리 이력의 reconciliationRunId로 연결한다.

## 날짜 이동 응답

POST /api/admin/clock/advance 성공 응답에 counts를 추가한다.

```json
{
  "from": "2026-12-15", "to": "2026-12-16",
  "counts": { "billsIssued": 1, "autoDebited": 1, "overdue": 0, "lapsed": 0, "voided": 0, "matured": 0 }
}
```

최초 from 초과~목표 날짜 이하의 성공 이력만 합산한다. 같은 요청을 다시 보내도 누적 건수가 늘어나지 않는다.
V13 이전의 하루 처리 이력은 복원하지 않으며 집계에도 포함되지 않는다.
청구서·납부는 건별, 실효·불성립은 계약별 처리 건수이다. 고유 고객 수를 뜻하지 않는다.

## 테스트

```bash
./gradlew test --tests 'kr.tave.minicore.daily.DailyWorkHistoryIntegrationTest'
```

실제 다섯 단계로 성공 항목·집계, 롤백 후 사라진 원본 id 보존, 장부 검사 연결,
반복·동시 재시도, 권한·범위·페이지, 성공 이력 저장 오류 시 롤백 후 실패 이력 보존을 검증한다.
