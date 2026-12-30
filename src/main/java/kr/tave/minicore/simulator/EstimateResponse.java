package kr.tave.minicore.simulator;

import kr.tave.minicore.product.domain.Sex;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 예상 계산 응답 (명세 5장). 값이 없는 칸은 null로 내려간다 (생략하지 않으므로 @JsonInclude(NON_NULL)를 붙이지 않는다).
 * netCost·betterIfSurrender·description은 채워서 내려준다. clauses는 아직 빈 배열이다.
 */
public record EstimateResponse(
        LocalDate basisDate,
        Input input,
        int insuranceAge,
        Plans plans,
        long monthlyPremiumDiff,
        ExampleCondition exampleCondition,
        List<Point> points,
        List<String> assumptions,
        List<Clause> clauses) {

    public record Input(JoinType joinType, LocalDate birthDate, Sex sex, int payTermYears, long amount) {
    }

    public record Plans(Plan standard, Plan halfSurrender) {
    }

    public record Plan(String productCode, long monthlyPremium) {
    }

    /** 화면에 반드시 표시할 예시표 기준 조건 (명세 4장). source는 출처 쪽 + 가정 이율 */
    public record ExampleCondition(String sex, int age, long amount, int payTermYears, String source) {
    }

    /**
     * @param betterIfSurrender 이 시점에 해약하면 실제 부담(netCost)이 작은 쪽: STANDARD | HALF | SAME.
     *                          금액을 알 수 없으면 null
     * @param description       화면에 그대로 보여 줄 설명 문장 (고정 템플릿, AI 아님)
     */
    public record Point(int elapsedYears, boolean paidUp, PlanPoint standard, PlanPoint halfSurrender,
                        String betterIfSurrender, String description) {
    }

    /** @param netCost 실제 부담 = 낸 돈 − 해약 시 받는 돈. 음수면 이득. 금액을 알 수 없으면 null */
    public record PlanPoint(long paidTotal, long remainingTotal, Surrender surrender, long deathBenefit,
                            Long netCost) {
    }

    public record Surrender(ExampleBasis basis, Long amount, BigDecimal rate) {
    }

    /** v1에서 채움 (policy_clause 조회). v0는 빈 배열 */
    public record Clause(String clauseId, String article, String paragraph, String title, String plainSummary) {
    }
}
