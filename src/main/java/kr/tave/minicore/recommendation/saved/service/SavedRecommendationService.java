package kr.tave.minicore.recommendation.saved.service;

import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.recommendation.saved.api.SaveRecommendationRequest;
import kr.tave.minicore.recommendation.saved.api.SavedRecommendationResponse;
import kr.tave.minicore.recommendation.saved.api.SavedRecommendationSummary;
import kr.tave.minicore.recommendation.saved.domain.SavedRecommendation;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import kr.tave.minicore.recommendation.saved.repository.SavedRecommendationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 추천 저장·목록·상세 (N5~N7). 저장 순서 (경진 님과 합의, 2026-12-13):
 *  1. 건강 정보가 들어왔는지 **먼저** 검사 → 있으면 400 (계산 서비스를 부르지도 않음)
 *  2. 건강 정보 없이 추천 계산(N4) 호출 → 화면 결과를 믿지 않고 서버가 다시 계산
 *  3. 계산 결과의 savable 확인 → false면 409
 *  4. 입력 조건 + ruleVersion + 순위 목록 저장
 * 같은 조건으로 두 번 저장하면 2건 (저장 이력. v0.5 8장 3번 제안: 멱등 예외)
 */
@Service
public class SavedRecommendationService {

    private final ObjectProvider<RecommendationCalculator> calculator;
    private final HealthSavePolicy healthPolicy;
    private final SavedRecommendationRepository repository;

    public SavedRecommendationService(ObjectProvider<RecommendationCalculator> calculator,
                                      HealthSavePolicy healthPolicy, SavedRecommendationRepository repository) {
        this.calculator = calculator;
        this.healthPolicy = healthPolicy;
        this.repository = repository;
    }

    @Transactional
    public SavedRecommendationResponse save(LoginUser me, SaveRecommendationRequest req) {
        // 1. 건강 정보 검사 (계산 전)
        if (!healthPolicy.isSavable(req.health())) {
            throw new ApiException(ErrorCode.HEALTH_INFO_NOT_SAVABLE,
                    "건강 정보가 포함된 추천은 저장할 수 없습니다. 건강 정보 없이 다시 계산해 주세요.");
        }

        // 2. 건강 정보 없이 다시 계산
        RecommendationCalculator.Request input = new RecommendationCalculator.Request(
                req.birthDate(), req.sex(), req.budgetWon(), req.purpose(), req.keepPlan(), null);
        RecommendationCalculator.Result result = calculatorOrUnavailable().calculate(input);

        // 3. 계산 결과도 저장 가능하다고 했는지
        if (!result.savable()) {
            throw new ApiException(ErrorCode.RECOMMENDATION_NOT_SAVABLE, "이 추천 결과는 저장할 수 없습니다.");
        }

        // 4. 저장
        SavedRecommendation saved = repository.save(SavedRecommendation.of(me.id(), input, result));
        return SavedRecommendationResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<SavedRecommendationSummary> list(LoginUser me, int page, int size) {
        Page<SavedRecommendation> rows = repository.findByUserIdOrderByIdDesc(me.id(), PageRequest.of(page, size));
        return new PageResponse<>(rows.getContent().stream().map(SavedRecommendationSummary::from).toList(),
                page, size, rows.getTotalElements());
    }

    /** 내 추천만. 남의 추천은 있어도 404 (존재를 숨김, v0.5 8장 8번 제안) */
    @Transactional(readOnly = true)
    public SavedRecommendationResponse detail(LoginUser me, long id) {
        return repository.findByIdAndUserId(id, me.id())
                .map(SavedRecommendationResponse::from)
                .orElseThrow(() -> new ApiException(ErrorCode.RECOMMENDATION_NOT_FOUND, "추천 없음: " + id));
    }

    /** 추천 계산(N4)이 아직 연결되지 않았으면 503 (경진 님 서비스 연결 전) */
    private RecommendationCalculator calculatorOrUnavailable() {
        RecommendationCalculator c = calculator.getIfAvailable();
        if (c == null) {
            throw new ApiException(ErrorCode.RECOMMENDATION_UNAVAILABLE, "추천 계산이 아직 준비되지 않았습니다.");
        }
        return c;
    }
}
