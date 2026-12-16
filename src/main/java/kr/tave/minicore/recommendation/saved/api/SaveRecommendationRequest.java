package kr.tave.minicore.recommendation.saved.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Positive;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.saved.port.HealthInfo;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;

import java.time.LocalDate;

/**
 * 추천 저장 요청 (N5). 본문은 추천 계산(N4) 요청과 같다.
 * health는 받기는 하지만 값이 있으면 400 HEALTH_INFO_NOT_SAVABLE (FE는 아예 빼고 보낸다).
 * 화면에서 본 추천 결과는 받지 않는다: 서버가 다시 계산해서 저장.
 */
public record SaveRecommendationRequest(
        @NotNull @Past LocalDate birthDate,
        @NotNull Sex sex,
        @NotNull @Positive Long budgetWon,
        @NotNull Purpose purpose,
        @NotNull KeepPlan keepPlan,
        HealthInfo health
) {
}
