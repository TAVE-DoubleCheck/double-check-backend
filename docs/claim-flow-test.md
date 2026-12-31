# 청구 전체 흐름 통합 테스트 (BE C)

소유: BE C. 이슈 #80. 같은 방식의 테스트: `docs/insurance-flow-test.md`(가입~장부 검사), `docs/nonpayment-lapse-test.md`(미납~실효).

## 왜

- 청구·심사·서류·지급 API 테스트는 계약을 SQL 로 직접 넣고 시작 → 실제 가입·납부에서 이어지는지는 모름
- 돈이 나가는 쪽은 여러 파트가 한 번에 맞물림: 계약(BE B) 종료·납입면제, 장부(BE D) 출금, 매일 처리(청구서·자동이체·실효)
- 이 테스트는 실제 API 만 순서대로 호출하고, 마지막에 장부 검사(BE D)로 돈이 맞는지 확인

## 실행

```bash
./gradlew test --tests 'kr.tave.minicore.flow.DeathClaimPayoutFlowIntegrationTest' \
               --tests 'kr.tave.minicore.flow.DisabilityWaiverFlowIntegrationTest'
```

- Docker 필요 (Testcontainers PostgreSQL 16). 상품 시드 `seed/product_seed.sql` 을 컨테이너에 복원
- 업무 날짜는 준비 단계에서 한 번만 SQL 로 맞추고, 그 뒤는 직원 날짜 이동 API 로만 이동

## 사망: `DeathClaimPayoutFlowIntegrationTest`

| 순서 | 호출 | 확인 |
| --- | --- | --- |
| 1 | 회원가입·로그인·보험료 조회·가입·첫 납부 | 계약 ACTIVE |
| 2 | 직원 사망 대리 접수 (사망일 = 이틀 전) | RECEIVED, 접수 경로 STAFF |
| 3 | 서류 대리 업로드 3종 → 확인 체크 | 각 201, verified true |
| 4 | 심사 시작 → 상세 → 승인 (다른 직원) | 사고일 계약 상태 ACTIVE, 점검 모두 통과, 지급 예정액 = 가입금액 |
| 5 | 지급 실행 | 계약 TERMINATED, 장부 출금 1줄 = 가입금액, 입금 변화 없음 |
| 6 | 같은 지급건 재실행 | 409 `PAYOUT_ALREADY_PAID`, 장부·계약 변화 없음 |
| 7 | 고객 청구 목록·직원 지급 목록 | 둘 다 PAID |
| 8 | 다음 두 납입일 지나기 | 새 청구서·입금·출금 없음, 장부 검사 불일치 0건, 실패한 매일 처리 0건 |

## 장해: `DisabilityWaiverFlowIntegrationTest`

| 순서 | 호출 | 확인 |
| --- | --- | --- |
| 1 | 가입·첫 납부·자동이체 켜기 → 다음 납입일 지나기 | 입금 2줄 (첫 납부 + 자동이체) |
| 2 | 고객 장해 청구 | 접수 경로 CUSTOMER |
| 3 | 고객 서류 업로드 3종 → 직원 확인 체크 | 내 서류 목록 3건 모두 verified |
| 4 | 심사 시작·판정 60 (관리자) → 승인 (다른 직원) | 청구 CLOSED, 계약 PREMIUM_WAIVED, 지급건 없음, 장부 변화 없음 |
| 5 | 이후 납입일 4번 지나기 | 새 청구서·자동이체 입금·실효 없음, 장부 검사 불일치 0건 |
| 6 | 고객 청구 목록 | CLOSED |

## 정한 것

| 정한 것 | 이유 |
| --- | --- |
| 승인자는 접수·판정 직원과 다른 계정 | 승인 규칙 보완(같은 직원 승인 금지)이 들어가도 테스트를 고치지 않게 |
| 필수 서류를 모두 올리고 확인 | 서류 확인 후 승인 규칙이 들어가도 그대로 동작 |
| 두 번째 직원은 DB 에 넣고 로그인은 실제 API | 직원 가입 API 가 없음 (관리자 1명만 설정으로 생성) |
| 장부는 API 가 아니라 장부 검사 결과 + 테이블 묶음 전후 비교 | "돈이 한 번만, 정해진 금액만" 을 한 번에 확인 |
| 시나리오마다 테스트 클래스 1개 (컨테이너 따로) | 업무 날짜가 전역 1개라 시나리오끼리 섞이지 않게 |
