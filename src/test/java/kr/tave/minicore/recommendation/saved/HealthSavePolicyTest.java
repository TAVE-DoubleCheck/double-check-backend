package kr.tave.minicore.recommendation.saved;

import kr.tave.minicore.recommendation.saved.port.HealthAnswer;
import kr.tave.minicore.recommendation.saved.port.HealthInfo;
import kr.tave.minicore.recommendation.saved.service.HealthSavePolicy;
import org.junit.jupiter.api.Test;

import static kr.tave.minicore.recommendation.saved.port.HealthAnswer.NOT_PROVIDED;
import static org.assertj.core.api.Assertions.assertThat;

/** 건강 정보가 있는 추천을 저장할 수 있는지 (팀 기준 미확정 부분은 설정으로) */
class HealthSavePolicyTest {

    private final HealthSavePolicy strict = new HealthSavePolicy(new RecommendationSaveProperties(false));
    private final HealthSavePolicy lenient = new HealthSavePolicy(new RecommendationSaveProperties(true));

    @Test
    void 건강_정보가_없으면_저장_가능() {
        assertThat(strict.isSavable(null)).isTrue();
        assertThat(lenient.isSavable(null)).isTrue();
    }

    @Test
    void 답이_하나라도_있으면_어느_설정이든_저장_불가() {
        assertThat(strict.isSavable(new HealthInfo(HealthAnswer.NO, NOT_PROVIDED))).isFalse();
        assertThat(lenient.isSavable(new HealthInfo(NOT_PROVIDED, HealthAnswer.YES))).isFalse();
    }

    @Test
    void 전부_입력_안_함은_설정에_따라_다르다() {
        HealthInfo allNotProvided = new HealthInfo(NOT_PROVIDED, NOT_PROVIDED);
        assertThat(strict.isSavable(allNotProvided)).as("기본: health 필드가 있으면 거절").isFalse();
        assertThat(lenient.isSavable(allNotProvided)).isTrue();
    }

    @Test
    void 건강_정보는_문자열로_찍혀도_값이_보이지_않는다() {
        assertThat(new HealthInfo(HealthAnswer.YES, HealthAnswer.YES).toString()).doesNotContain("YES");
    }
}
