package kr.tave.minicore.recommendation.service;

import jakarta.validation.Validator;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.api.RecommendationResult;
import kr.tave.minicore.recommendation.saved.service.HealthSavePolicy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** N4 진입점. HTTP와 N5 내부 호출에 같은 입력 검증·건강정보 정책을 적용한다. */
@Service
public class RecommendationService {
    private final Validator validator;
    private final ClockService clock;
    private final HealthSavePolicy healthPolicy;
    private final ObjectProvider<RecommendationEngine> engines;

    public RecommendationService(Validator validator, ClockService clock, HealthSavePolicy healthPolicy,
                                 ObjectProvider<RecommendationEngine> engines) {
        this.validator = validator;
        this.clock = clock;
        this.healthPolicy = healthPolicy;
        this.engines = engines;
    }

    public RecommendationResult recommend(RecommendationRequest request) {
        if (request == null || !validator.validate(request).isEmpty()) {
            // rejectedValue나 요청 자체를 예외에 포함하지 않는다.
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "추천 입력의 필수값과 예산을 확인하세요.");
        }
        if (request.birthDate().isAfter(clock.today())) {
            throw new ApiException(ErrorCode.BIRTH_DATE_IN_FUTURE, "생년월일은 업무 날짜 이후일 수 없습니다.");
        }
        RecommendationEngine engine = engines.getIfAvailable();
        if (engine == null) {
            throw new ApiException(ErrorCode.RECOMMENDATION_UNAVAILABLE, "추천 계산이 아직 준비되지 않았습니다.");
        }
        var result = engine.calculate(request);
        boolean healthUsed = request.health() != null && request.health().hasAnyAnswer();
        return new RecommendationResult(result.ruleVersion(), healthUsed, healthPolicy.isSavable(request.health()),
                result.items(), result.excluded(), result.notices());
    }
}
