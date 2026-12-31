package kr.tave.minicore.product.example;

import java.math.BigDecimal;
import java.util.List;

/**
 * GET /api/products/{productCode}/surrender-examples 응답 (API v0.5 N2).
 * 상품요약서에 공시된 예시표를 그대로 준다. 사용자 조건으로 다시 계산하거나 공시되지 않은 시점을 채우지 않는다.
 */
public record SurrenderExampleResponse(
        String productCode,
        Condition condition,
        List<Point> points,
        List<String> notices,
        Source source) {

    /**
     * 예시의 기준 조건. 이 조건이 아니면 금액이 다르다.
     *
     * @param insureTerm     화면 표시용 보험기간. "종신" 또는 "80세 만기"
     * @param monthlyPremium 예시표의 1년 납입액 ÷ 12
     */
    public record Condition(String sex, int joinAge, long amount, int payTermYears,
                            String insureTerm, long monthlyPremium, BigDecimal assumedDisclosedRate) {
    }

    /**
     * @param age         그 시점의 나이 (가입나이 + 경과 연수)
     * @param paidUp      보험료를 다 낸 시점인가
     * @param matured     보험기간이 끝나는 시점(만기)인가. 종신은 항상 false
     * @param minAmount   최저해약환급금 (공시이율이 내려가도 보장되는 금액)
     * @param amount      예시 해약환급금
     * @param rate        환급률(%) = amount ÷ paidTotal, 소수 첫째 자리 반올림
     * @param difference  amount − paidTotal. 음수면 낸 돈보다 적게 받는다
     * @param description 화면에 그대로 보여 줄 문장 (고정 템플릿, AI 아님)
     */
    public record Point(int elapsedYears, int age, boolean paidUp, boolean matured, long paidTotal,
                        long minAmount, long amount, BigDecimal rate, long difference, String description) {
    }

    /** 근거 문서와 쪽 */
    public record Source(String document, int page) {
    }
}
