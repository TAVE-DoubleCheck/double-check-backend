package kr.tave.minicore.contract.surrender;

import kr.tave.minicore.contract.surrender.SurrenderEstimateResponse.Point;
import kr.tave.minicore.simulator.EstimateCalculator.Surrender;

import java.math.BigDecimal;
import java.util.List;

/**
 * 해약 예상 화면에 그대로 보여 줄 설명 문장. 서버가 계산한 값만 끼워 넣는 고정 템플릿이다 (AI 아님).
 * 나중에 LLM으로 풀어쓰더라도 숫자가 다르면 이 문장을 쓴다.
 */
final class SurrenderDescriptions {

    static final List<String> NOTICES = List.of(
            "예상 금액만 보여 드려요. 실제 해약은 이 서비스에서 지원하지 않아요.",
            "해지는 언제든 할 수 있어요. 여기서는 상품요약서에 공시된 시점의 예시만 보여 드려요.",
            "매달 정상 납부를 가정한 값이에요.");

    private static final String NO_EXAMPLE = "이 계약 조건에 맞는 공시 예시가 없어요.";

    private SurrenderDescriptions() {
    }

    static String later(int years, Surrender s, Long difference) {
        if (s.rate() == null) {
            return NO_EXAMPLE;
        }
        return s.amount() == null
                ? "예시 조건에서는 " + years + "년 후 해약하면 낸 돈의 " + percent(s.rate())
                        + "를 돌려받아요. 내 계약의 실제 금액은 달라요."
                : years + "년 후 해약하면 " + won(s.amount()) + "을 돌려받아요. " + compared(difference);
    }

    static String now(long paidTotal, Point matched, Long difference, Point previous, Point next) {
        String paid = "지금까지 " + won(paidTotal) + "을 냈어요. ";
        if (matched != null && matched.amount() != null) {
            return paid + "지금 해약하면 " + won(matched.amount()) + "을 돌려받아요. " + compared(difference);
        }
        if (matched != null && matched.rate() != null) {
            return paid + "예시 조건에서는 이 시점의 환급률이 " + percent(matched.rate())
                    + "예요. 내 계약의 실제 금액은 달라요.";
        }
        String around = around(previous, next);
        return around.isEmpty() ? paid + NO_EXAMPLE
                : paid + "공시 예시의 환급률은 " + around + "예요. 지금 시점의 금액은 공시되어 있지 않아요.";
    }

    private static String around(Point previous, Point next) {
        return java.util.stream.Stream.of(previous, next)
                .filter(p -> p != null && p.rate() != null)
                .map(p -> p.elapsedYears() + "년 " + percent(p.rate()))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static String compared(long difference) {
        if (difference == 0) {
            return "낸 돈과 같아요.";
        }
        return "낸 돈보다 " + won(Math.abs(difference)) + (difference < 0 ? " 적어요." : " 많아요.");
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }

    private static String percent(BigDecimal rate) {
        return rate.toPlainString() + "%";
    }
}
