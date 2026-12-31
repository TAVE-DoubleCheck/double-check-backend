package kr.tave.minicore.claim.domain;

// 새 파일 (#40): 청구·지급 이름표(event_code) 단위 테스트 (DB·Docker 없이).
//   1) 코드의 이름표가 전부 시드(seed/reference_seed.sql 의 policy_clause)에 있는지 → 시드 이름이 바뀌면 여기서 실패
//   2) 점검·거절 사유 → 이름표 연결이 이슈 #40 표와 같은지

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimEventCodeTest {

    /** 시드의 policy_clause INSERT 에서 각 행 마지막 값(event_code)을 모은다 */
    @Test
    void 모든_이름표가_policy_clause_시드에_있다() throws IOException {
        String seed = Files.readString(Path.of("seed/reference_seed.sql"), StandardCharsets.UTF_8); // Gradle 테스트 작업 폴더 = 프로젝트 루트
        int start = seed.indexOf("INSERT INTO policy_clause");
        assertThat(start).as("시드에 policy_clause INSERT 없음").isNotNegative();
        String block = seed.substring(start, seed.indexOf(";\n", start));

        Set<String> seedCodes = new java.util.HashSet<>();
        Matcher m = Pattern.compile("'([A-Z][A-Z0-9_]+)'\\s*\\)").matcher(block); // 행 끝 '이름표')
        while (m.find()) {
            seedCodes.add(m.group(1));
        }
        Set<String> ours = Arrays.stream(ClaimEventCode.values()).map(Enum::name).collect(Collectors.toSet());

        assertThat(seedCodes).as("시드에 없는 이름표가 코드에 있음").containsAll(ours);
    }

    /** 점검 → 이름표: 1 실효, 2 계약 성립, 3·4 납입면제 조항, 5·6 없음 */
    @Test
    void 점검별_이름표() {
        assertThat(ClaimCheck.COVERED_ON_ACCIDENT_DATE.eventCode()).isEqualTo(ClaimEventCode.CONTRACT_LAPSED);
        assertThat(ClaimCheck.AFTER_CONTRACT_START.eventCode()).isEqualTo(ClaimEventCode.CONTRACT_ACTIVATED);
        assertThat(ClaimCheck.WITHIN_PAY_TERM.eventCode()).isEqualTo(ClaimEventCode.PREMIUM_WAIVED);
        assertThat(ClaimCheck.DISABILITY_RATE_50.eventCode()).isEqualTo(ClaimEventCode.PREMIUM_WAIVED);
        assertThat(ClaimCheck.BENEFICIARY_MATCH.eventCode()).isNull();
        assertThat(ClaimCheck.NOT_DUPLICATE.eventCode()).isNull();
    }

    /** 거절 사유 → 이름표: 점검과 같은 조항, 면책만 제5조 */
    @Test
    void 거절_사유별_이름표() {
        assertThat(RejectReason.NOT_COVERED.eventCode()).isEqualTo(ClaimEventCode.CONTRACT_LAPSED);
        assertThat(RejectReason.EXEMPTION_ARTICLE_5.eventCode()).isEqualTo(ClaimEventCode.CLAIM_REJECTED_EXEMPTION);
        assertThat(RejectReason.DUPLICATE.eventCode()).isNull();
        for (ClaimCheck c : ClaimCheck.values()) { // 점검 실패 → 거절 사유로 이어져도 근거 조항은 같다
            assertThat(RejectReason.valueOf(c.rejectReason()).eventCode()).as(c.name()).isEqualTo(c.eventCode());
        }
    }

    /** 실패 점검 여러 개 → 근거 없는 것 빼고, 같은 조항은 한 번만 */
    @Test
    void 실패_점검_목록의_이름표는_중복_없이() {
        List<String> codes = ClaimEventCode.forChecks(List.of(
                ClaimCheck.COVERED_ON_ACCIDENT_DATE, ClaimCheck.WITHIN_PAY_TERM,
                ClaimCheck.DISABILITY_RATE_50, ClaimCheck.NOT_DUPLICATE));
        assertThat(codes).containsExactly("CONTRACT_LAPSED", "PREMIUM_WAIVED");
    }
}
