package kr.tave.minicore.recommendation.saved.api;

import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.saved.domain.SavedRecommendation;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 저장한 추천 상세 (N5 저장 응답, N7 상세).
 *
 * @param condition   저장 당시 입력 조건 (건강 정보 없음)
 * @param ruleVersion 저장 당시 적용된 추천 규칙 버전 (예: v0)
 */
public record SavedRecommendationResponse(
        long id,
        Instant createdAt,
        String ruleVersion,
        Condition condition,
        List<Item> items
) {
    public record Condition(LocalDate birthDate, Sex sex, long budgetWon, Purpose purpose, KeepPlan keepPlan) {
    }

    public record Item(int rank, String productCode, Long monthlyPremium,
                       List<String> reasonCodes, List<String> reasonTexts) {
    }

    public static SavedRecommendationResponse from(SavedRecommendation r) {
        return new SavedRecommendationResponse(r.getId(), r.getCreatedAt(), r.getRuleVersion(),
                new Condition(r.getBirthDate(), r.getSex(), r.getBudgetWon(), r.getPurpose(), r.getKeepPlan()),
                r.getItems().stream()
                        .map(i -> new Item(i.getRank(), i.getProductCode(), i.getMonthlyPremium(),
                                i.getReasonCodes(), i.getReasonTexts()))
                        .toList());
    }
}
