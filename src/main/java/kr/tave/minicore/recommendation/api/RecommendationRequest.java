package kr.tave.minicore.recommendation.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.saved.port.HealthInfo;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;

import java.time.LocalDate;

/** N4 입력. 생년월일의 미래 여부는 서버 시간이 아닌 ClockService의 업무 날짜로 검증한다. */
@JsonDeserialize(using = RecommendationRequestDeserializer.class)
public record RecommendationRequest(
        @NotNull LocalDate birthDate,
        @NotNull Sex sex,
        @NotNull @Positive Long budgetWon,
        @NotNull Purpose purpose,
        @NotNull KeepPlan keepPlan,
        HealthInfo health
) {
    @Override
    public String toString() {
        return "RecommendationRequest[redacted]";
    }
}
