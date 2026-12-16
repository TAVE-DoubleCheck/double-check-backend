package kr.tave.minicore.recommendation.api;

import java.util.List;

/** N4 결과. AI 설명은 조건부 후속 작업으로, 현재는 null이다. */
public record RecommendationResult(
        String ruleVersion, boolean healthInfoUsed, boolean savable,
        List<Item> items, List<Excluded> excluded, List<String> notices
) {
    public RecommendationResult {
        items = List.copyOf(items);
        excluded = List.copyOf(excluded);
        notices = List.copyOf(notices);
    }

    public record Item(int rank, String productCode, long monthlyPremium,
                       List<String> reasonCodes, List<String> reasonTexts, String aiExplanation) {
        public Item {
            reasonCodes = List.copyOf(reasonCodes);
            reasonTexts = List.copyOf(reasonTexts);
        }
    }

    public record Excluded(String productCode, List<String> reasonCodes) {
        public Excluded { reasonCodes = List.copyOf(reasonCodes); }
    }

    // 이유 코드와 추천 상품 조합에서도 건강 정보가 추론될 수 있어 로그용 문자열을 숨긴다.
    @Override
    public String toString() { return "RecommendationResult[redacted]"; }
}
