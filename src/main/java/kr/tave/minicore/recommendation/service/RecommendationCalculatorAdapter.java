package kr.tave.minicore.recommendation.service;

import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;

/** N5의 기존 포트와 N4 DTO 사이의 변환만 담당한다. */
public class RecommendationCalculatorAdapter implements RecommendationCalculator {
    private final RecommendationService service;

    public RecommendationCalculatorAdapter(RecommendationService service) { this.service = service; }

    @Override
    public Result calculate(Request request) {
        var result = service.recommend(new RecommendationRequest(request.birthDate(), request.sex(),
                request.budgetWon(), request.purpose(), request.keepPlan(), request.health()));
        return new Result(result.ruleVersion(), result.healthInfoUsed(), result.savable(),
                result.items().stream().map(item -> new Item(item.rank(), item.productCode(),
                        item.monthlyPremium(), item.reasonCodes(), item.reasonTexts())).toList(),
                result.excluded().stream().map(item -> new Excluded(item.productCode(), item.reasonCodes())).toList());
    }
}
