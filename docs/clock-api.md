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
- 날짜 이동 API는 이번 구현 범위에 포함하지 않는다.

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
Swagger에는 `/api/admin/clock`만 표시한다.
고객의 미래 시점 선택은 예상 계산용이며 공용 업무 날짜를 조회하거나 변경하는 기능이 아니다.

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
```
