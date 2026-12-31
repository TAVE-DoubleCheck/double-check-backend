package kr.tave.minicore.claim.domain;

// 새 파일 (#40): 청구·지급 엔진 결과 이름표 (event_code). 이름표 1개 = 약관 조항 1개 (policy_clause.event_code UNIQUE).
//   FE·시뮬레이터 설명은 이 이름으로 policy_clause 를 조회해 "약관 제28조①" 같은 근거를 보여 준다.
//   이름은 seed/reference_seed.sql 과 같아야 한다 → ClaimEventCodeSeedTest 가 어긋나면 실패.
//   시드 이름이 바뀌면 이 파일만 고친다.

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** 청구·지급 결과 이름표 */
public enum ClaimEventCode {
    CLAIM_SUBMITTED,              // 청구 접수 (제8조①)
    CONTRACT_LAPSED,              // 사고일에 보장 중 아님 = 실효 (제28조①), 계약 쪽 이름표 재사용
    CONTRACT_ACTIVATED,           // 계약 성립 전 사고 (제25조①), 계약 쪽 이름표 재사용
    PREMIUM_WAIVED,               // 납입면제 / 지급률 50% 기준 / 납입기간 (제4조①)
    CLAIM_REJECTED_EXEMPTION,     // 면책 거절 (제5조)
    DEATH_PAID,                   // 사망보험금 지급 (별표1)
    CONTRACT_TERMINATED_BY_DEATH; // 사망으로 계약 종료 (제24조)

    /** 이름표 목록 → 응답용 문자열 (null 빼고, 중복 없이, 들어온 순서대로) */
    public static List<String> names(Collection<ClaimEventCode> codes) {
        return codes.stream().filter(Objects::nonNull).distinct().map(Enum::name).toList();
    }

    /** 실패한 점검들 → 근거 이름표 (근거 조항이 없는 점검 5·6은 빠짐) */
    public static List<String> forChecks(Collection<ClaimCheck> failed) {
        return names(failed.stream().map(ClaimCheck::eventCode).toList());
    }
}
