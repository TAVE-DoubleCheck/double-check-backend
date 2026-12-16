package kr.tave.minicore.recommendation.saved;

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.saved.api.SaveRecommendationRequest;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import kr.tave.minicore.recommendation.saved.service.HealthSavePolicy;
import kr.tave.minicore.recommendation.saved.service.SavedRecommendationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 추천 계산(N4)이 아직 연결되지 않았으면 앱은 뜨고, 저장만 503으로 거절한다 */
class SavedRecommendationServiceUnavailableTest {

    @Test
    void 계산기가_없으면_503() {
        var service = new SavedRecommendationService(
                new StaticListableBeanFactory().getBeanProvider(RecommendationCalculator.class),
                new HealthSavePolicy(new RecommendationSaveProperties(false)), null);
        var req = new SaveRecommendationRequest(LocalDate.of(1986, 10, 1), Sex.M, 50_000L,
                Purpose.DEATH, KeepPlan.KEEP_TO_END, null);

        assertThatThrownBy(() -> service.save(new LoginUser(1L, "a@test.local", Role.CUSTOMER), req))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(ErrorCode.RECOMMENDATION_UNAVAILABLE);
    }
}
