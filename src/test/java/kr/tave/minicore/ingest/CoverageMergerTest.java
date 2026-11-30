package kr.tave.minicore.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import kr.tave.minicore.ingest.CoverageMerger.Paragraph;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CoverageMergerTest {

    private final List<ApiModels.CoverageLine> lines =
            new ApiResponseParser(new ObjectMapper()).parseCoverage(Fixtures.read("coverage_page1_real.json")).items();

    @Test
    void 납입면제_각주는_사망보험금_조건과_분리된_부가조건_문단이_된다() {
        List<Paragraph> p = CoverageMerger.merge(lines).stream()
                .filter(x -> x.insuNm().equals(Fixtures.COVERAGE_NAME_MAP.get("4008400")))
                .toList();

        assertThat(p).hasSize(2);

        assertThat(p.get(0).benefitName()).isEqualTo("사망보험금");
        assertThat(p.get(0).note()).isFalse();
        assertThat(p.get(0).text()).isEqualTo("보험기간 중 사망하였을 때");

        assertThat(p.get(1).benefitName()).isEqualTo("사망보험금");
        assertThat(p.get(1).note()).isTrue();
        assertThat(p.get(1).sourceLineNo()).isEqualTo(4);
        assertThat(p.get(1).text())
                .startsWith("보험료 납입기간 중")
                .contains("원인으로 여러 신체부위의")           // 줄바꿈 지점이 공백 1칸으로 이어짐
                .endsWith("차회 이후의 보험료 납입을 면제합니다.");
    }

    /** 당뇨안심 2504 실제 응답 (2026-11-28 적재 원문, 21줄) */
    private final List<ApiModels.CoverageLine> diabetes =
            new ApiResponseParser(new ObjectMapper()).parseCoverage(Fixtures.read("coverage_diabetes_real.json")).items();

    @Test
    void 두_줄로_나뉜_급부명은_하나로_합친다_당뇨안심() {
        List<Paragraph> p = CoverageMerger.merge(diabetes);

        assertThat(p).extracting(Paragraph::benefitName).containsExactly(
                "사망보험금",
                "장해보험금",
                "당뇨병(당화혈색소 6.5%이상)진단보험금",
                "당뇨병(당화혈색소 7.5%이상)진단보험금",
                "당뇨병(당화혈색소 9.0%이상)진단보험금",
                "인슐린치료보험금",
                "인슐린치료보험금",          // 부가조건(납입면제) 문단
                "플러스사망보험금");

        Paragraph diag65 = p.get(2);
        assertThat(diag65.sourceLineNo()).isEqualTo(7);   // 급부가 시작된 줄
        assertThat(diag65.note()).isFalse();
        assertThat(diag65.text()).isEqualTo(
                "보험기간 중 당뇨보장개시일 이후에 “당뇨병(당화혈색소 6.5%이상)”으로 "
                        + "진단이 확정되었을 때 (보험기간 중 최초 1회에 한하여 지급함)");
    }

    @Test
    void 빈_줄_없이_이어진_별표_문장은_본문과_분리된_부가조건이_된다_당뇨안심() {
        List<Paragraph> insulin = CoverageMerger.merge(diabetes).stream()
                .filter(x -> x.benefitName().equals("인슐린치료보험금"))
                .toList();

        assertThat(insulin).hasSize(2);
        assertThat(insulin.get(0).note()).isFalse();
        assertThat(insulin.get(0).text())
                .startsWith("보험기간 중 “인슐린치료”를 받았을 때")
                .endsWith("☞ 보험계약일부터 1년이상")             // 금액은 API에 없음 (원문 그대로)
                .doesNotContain("납입을 면제");
        assertThat(insulin.get(1).note()).isTrue();
        assertThat(insulin.get(1).sourceLineNo()).isEqualTo(17);
        assertThat(insulin.get(1).text())
                .startsWith("보험료 납입기간 중")
                .endsWith("차회 이후의 보험료 납입을 면제합니다.");
    }

    @Test
    void 괄호_검사() {
        assertThat(CoverageMerger.hasUnclosedParen("당뇨병(당화혈색소")).isTrue();
        assertThat(CoverageMerger.hasUnclosedParen("당뇨병(당화혈색소 6.5%이상)진단보험금")).isFalse();
        assertThat(CoverageMerger.hasUnclosedParen("사망보험금")).isFalse();
    }

    @Test
    void 섹션_머리말_주계약은_문단으로_만들지_않는다() {
        assertThat(CoverageMerger.merge(lines)).noneMatch(x -> x.benefitName().contains("주계약"));
    }
}
