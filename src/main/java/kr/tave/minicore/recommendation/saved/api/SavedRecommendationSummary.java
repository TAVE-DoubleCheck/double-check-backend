package kr.tave.minicore.recommendation.saved.api;

import kr.tave.minicore.recommendation.saved.domain.SavedRecommendation;
import kr.tave.minicore.recommendation.saved.domain.SavedRecommendationItem;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;

import java.time.Instant;
import java.util.List;

/**
 * 저장한 추천 목록의 1줄 (N6).
 *
 * @param productCodes 추천 순위대로 상품코드 (카드에 "1위 ○○ 외 2개" 표시용)
 */
public record SavedRecommendationSummary(
        long id,
        Instant createdAt,
        String ruleVersion,
        long budgetWon,
        Purpose purpose,
        KeepPlan keepPlan,
        List<String> productCodes
) {
    public static SavedRecommendationSummary from(SavedRecommendation r) {
        return new SavedRecommendationSummary(r.getId(), r.getCreatedAt(), r.getRuleVersion(), r.getBudgetWon(),
                r.getPurpose(), r.getKeepPlan(),
                r.getItems().stream().map(SavedRecommendationItem::getProductCode).toList());
    }
}
