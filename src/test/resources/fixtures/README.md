# 테스트 픽스처

| 파일 | 출처 |
|---|---|
| `terms_hanaro_real.json` | 실제 응답 (약관 API, 하나로 검색, 2026-10-27 미리보기) |
| `coverage_page1_real.json` | 실제 응답 (보장 API 1페이지 20줄, 2026-10-27 미리보기) |
| `premium_anjeonbelt_0W_real.json` | 실제 응답 (보험료 API, 0세 여성, 2026-10-27 미리보기) |
| `premium_hanaro_30M_SYNTHETIC.json` | **합성 데이터.** 구조만 실제와 같다. 금액은 `4008400 / 10년 / 99 = 33070원`만 실제 관찰값이고 나머지는 임의값이다. 실제 응답으로 교체 권장 |
| `coverage_diabetes_real.json` | 실제 응답 (보장 API, `INSU_NM=당뇨안심`, 21줄, 2026-11-28 적재 원문 `raw_api_response`에서 추출). 급부명 두 줄 분할 · 빈 줄 없는 `*` 부가조건 패턴 |
