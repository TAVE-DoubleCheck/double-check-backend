# 직원용 시스템 날짜 조회 API

## 요청과 응답

`GET /api/admin/clock`은 직원 시연·테스트용 업무 날짜를 조회한다. ADMIN 권한이 필요하다.
요청 파라미터와 요청 본문은 없다. 성공하면 HTTP 200을 반환한다.

```json
{
  "businessDate": "2026-11-12"
}
```

- 날짜는 `YYYY-MM-DD` 형식이다. 기존 보험료 계산 응답의 `businessDate`와 이름을 통일한다.
- 날짜의 원본은 `system_clock`의 `id = 1` 행에 있는 `business_date`이다.
- 기존 `ClockService.today()`를 사용하며, 서버 운영체제의 오늘 날짜로 대체하지 않는다.
- 조회 요청은 업무 날짜를 변경하지 않는다. 응답은 `Cache-Control: no-store`로 전송한다.
- 직원용 날짜 이동은 아래 POST /api/admin/clock/advance를 사용한다.

## 인증 모듈 연동

로그인 모듈(`docs/auth.md`)이 연결되어 `Authorization: Bearer {accessToken}` 헤더의 JWT를 검증한다.
토큰이 없거나 만료·위조되면 컨트롤러까지 오지 않고 보안 설정에서 HTTP 401을 반환한다.

```json
{
  "code": "UNAUTHORIZED",
  "message": "로그인이 필요합니다."
}
```

고객(CUSTOMER) 토큰으로 요청하면 403 `FORBIDDEN`을 반환한다.
JWT 검증과 권한 검사는 SecurityConfig의 `/api/admin/**` 규칙을 사용한다.

## 고객용 경로 제거

v0.5에서 `GET /api/clock` 컨트롤러를 제거했다. 리다이렉트나 호환용 별칭을 제공하지 않는다.
FE는 고객 화면 날짜 배지와 기존 조회 호출을 제거한다.
인증된 고객·직원이 기존 경로를 호출하면 404이며, 비로그인은 공통 인증 규칙에 따라 401이다.
Swagger에는 직원용 `/api/admin/clock`과 `/api/admin/clock/advance`만 표시한다.
고객의 미래 시점 선택은 예상 계산용이며 공용 업무 날짜를 조회하거나 변경하는 기능이 아니다.

## 업무 날짜 이동

`POST /api/admin/clock/advance`는 ADMIN 전용이다. 고객은 403, 비로그인은 401이다.
요청 예:

```json
{ "from": "2026-12-14", "days": 3 }
```

- 먼저 GET /api/admin/clock으로 업무 날짜를 읽어 from에 넣는다.
- from은 필수이고 days(정수 1~366) 또는 months(정수 1~12) 중 하나만 보낸다.
- 동기 실행 부담을 제한하기 위해 한 요청의 최대 범위를 위와 같이 정한다.
- 문자열·소수·정수 범위 초과·잘못된 날짜·누락·동시 지정은 400 VALIDATION_ERROR이다.
- 목표는 from에 기간을 더한 날짜이며 월 이동은 달력 기준이다. 1월 31일 + 1개월은 2월 말일이다.
- 재전송·실패 후 재요청에서는 같은 from과 기간을 그대로 보낸다. 서버 현재 날짜에 다시 더하지 않는다.
- from보다 현재 날짜가 과거이거나, 현재 날짜가 목표를 이미 넘었으면 409 CLOCK_ADVANCE_CONFLICT이다.
- 현재 날짜가 from과 목표 사이이면 남은 날짜만 처리한다. 목표와 같으면 처리 없이 성공한다.

성공 시 200, Cache-Control: no-store와 다음 결과를 반환한다.

```json
{
  "from": "2026-12-14", "to": "2026-12-17",
  "counts": { "billsIssued": 0, "autoDebited": 0, "overdue": 0, "lapsed": 0, "voided": 0, "matured": 0 }
}
```

실제로는 기존 DailyWorkService가 하루씩 다섯 업무 단계를 실행한다.
실패한 날만 롤백하고 이전에 완료한 날은 유지한다. 기간 전체를 묶는 외부 트랜잭션은 사용하지 않는다.
동시 요청은 기존 system_clock 행 잠금을 사용하며 같은 날짜가 중복 처리되지 않는다.
to는 해당 요청의 목표 도달 결과이다. 다른 요청이 추가 진행할 수 있으므로 최신 날짜는 GET으로 확인한다.

장부 검사 실패 시 409 응답 예:

```json
{
  "code": "RECONCILIATION_FAILED",
  "message": "장부 검사 불일치로 날짜 이동을 중단했습니다.",
  "details": {
    "from": "2026-12-14",
    "targetDate": "2026-12-17",
    "failedDate": "2026-12-16",
    "stoppedAt": "2026-12-15",
    "runId": 10
  }
}
```

runId는 롤백과 별도로 저장된 검사 기록이다. 기존 장부 검사 API로 불일치를 조회한다.
다른 업무 단계 오류는 500 DAILY_WORK_FAILED와 실패 날짜를 반환하고 내부 오류 문구는 숨긴다.
stoppedAt은 이 요청이 실패한 날의 직전 날짜이다. 다른 동시 요청의 최신 결과를 뜻하지 않는다.
DB 연결·트랜잭션 시작·커밋 등 기반 오류는 공통 INTERNAL_ERROR로 응답할 수 있다.
성공 응답에는 counts(청구서 발행·자동이체·미납·실효·불성립·만기)를 추가한다.
실패 details에는 가능하면 batchRunId도 제공한다. 기존 runId는 장부 검사 id이므로 서로 구분한다.
이력 조회·날짜별 재시도·집계 범위는 [하루 처리 이력](daily-work-history.md)을 참고한다.
이 엔드포인트는 공용 업무 날짜와 업무 데이터를 변경하며 고객용 예상 조회에서 사용하지 않는다.

## 검증

`ClockApiIntegrationTest`는 Testcontainers PostgreSQL과 Flyway를 사용한다.
인증은 `JwtProvider`로 발급한 실제 JWT를 헤더에 넣어 확인한다.
DB 날짜 조회, 조회 시 데이터 유지, 날짜 변경 즉시 반영, 캐시 방지 헤더,
비로그인·검증되지 않은 Bearer 헤더의 401, 고객 토큰의 403, 이전 경로의 404와 OpenAPI 경로를 확인한다.
`PublicApiSecurityTest`는 테스트 전용 컨트롤러로 공개 메서드와 보호 경로를 구분해 검증한다.
테스트 전용 컨트롤러는 앱 스캔 범위 밖에 있어 실제 API로 등록되지 않는다.

```bash
./gradlew test --tests 'kr.tave.minicore.clock.api.ClockApiIntegrationTest'
./gradlew test --tests 'kr.tave.minicore.auth.security.PublicApiSecurityTest'
./gradlew test --tests 'kr.tave.minicore.clock.api.ClockAdvance*'
```
