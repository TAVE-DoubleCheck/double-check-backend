# 상품 데이터 적재 실행·이력 API (직원)

> 담당 BE A · 통합안 v0.5의 `POST /api/admin/ingest`, `GET /api/admin/ingest/logs` · 마이그레이션 V16

## 왜 필요한가
상품·보험료·보장은 우체국보험 공공 API에서 가져와 DB에 넣는다(적재). 지금까지는 서버를 재시작해야만 다시 적재할 수 있었고,
누가 언제 돌렸는지 남지 않았다. 직원이 화면에서 실행하고 결과를 확인할 수 있게 한다.

## 1. 적재 실행 `POST /api/admin/ingest`
요청 본문 없음. 1회에 공공 API를 약 288번 불러 몇 분이 걸리므로 **시작만 하고 바로 202**로 응답한다.

```json
{ "runId": 3, "triggerType": "MANUAL", "requestedBy": 1, "businessDate": "2026-12-31",
  "status": "RUNNING", "startedAt": "2026-12-31T05:00:00Z", "finishedAt": null, "message": null, "apis": [] }
```

| 상태 | 코드 | 언제 |
|---|---|---|
| 409 | `INGEST_ALREADY_RUNNING` | 이미 적재가 실행 중 |
| 409 | `INGEST_NOT_CONFIGURED` | 서버에 공공데이터 인증키(`DATA_GO_KR_SERVICE_KEY`)가 없음 |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | 비로그인 / 고객 |

## 2. 적재 이력 `GET /api/admin/ingest/logs?page=0&size=20`
최신순. `{ items, page, size, total }`, `size`는 1~100.

| 필드 | 뜻 |
|---|---|
| `triggerType` | `STARTUP` 서버 기동 때 자동 / `MANUAL` 직원 실행 |
| `requestedBy` | 실행한 직원의 회원 id. `STARTUP`이면 null |
| `status` | `RUNNING` / `SUCCESS` / `FAILED` |
| `message` | 성공 = 적재 리포트, 실패 = 원인, 실행 중 = null |
| `apis[]` | `TERMS` 약관 / `PREMIUM` 보험료 / `COVERAGE` 보장별 `status`, `callCount`, `rowCount` |

**화면 연결**: 실행 버튼을 누른 뒤 이 API를 5초 정도 간격으로 다시 부르고, 맨 위 항목이 `RUNNING`이 아니면 멈춘다.
실행 중에는 `callCount`가 늘어나므로 진행 상황을 보여 줄 수 있다.

## 정합성 규칙
- **한 번에 하나만**: `ingest_run`의 부분 유니크 인덱스가 `RUNNING`을 1건으로 제한한다. 동시에 눌러도 1건만 202, 나머지는 409.
- **실패하면 상품 데이터는 그대로**: 저장은 한 트랜잭션이다. 실행 기록과 받은 원문은 실패해도 남는다.
- **다시 실행해도 중복 없음**: 같은 상품·버전·조건은 갱신(upsert)한다. 요율이 바뀌어도 기존 계약은 가입 때 저장한 보험료를 쓴다.
- **중단 복구**: 적재 도중 서버가 꺼지면 다음 기동 때 `FAILED`로 정리한다. 그러지 않으면 다음 적재를 계속 막는다.
- 실패 원인에 인증키가 섞이면 `***`로 가린다.

## 단순화·한계
- 서버 1대를 전제로 한다. 여러 대면 다른 서버에서 돌고 있는 적재를 중단된 것으로 볼 수 있다.
- 실행 취소 기능은 없다.
- V16 이전의 `ingest_log`는 어느 실행에 속했는지 알 수 없어 이력에 나오지 않는다 (DB에는 남아 있음).
- 공공 API에 일일 호출 한도가 있으니 필요할 때만 실행한다.
