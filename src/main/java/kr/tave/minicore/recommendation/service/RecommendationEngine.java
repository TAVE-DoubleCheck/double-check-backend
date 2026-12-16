package kr.tave.minicore.recommendation.service;

import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.api.RecommendationResult;

import java.util.List;

/** 상품별 기본 조건 확정 후 구현할 계산 경계. 구현체는 조회·계산만 하고 저장하지 않는다. */
public interface RecommendationEngine {
    Calculation calculate(RecommendationRequest request);

    record Calculation(String ruleVersion, List<RecommendationResult.Item> items,
                       List<RecommendationResult.Excluded> excluded, List<String> notices) {
        public Calculation {
            items = List.copyOf(items);
            excluded = List.copyOf(excluded);
            notices = List.copyOf(notices);
        }

        @Override
        public String toString() { return "Calculation[redacted]"; }
    }
}
