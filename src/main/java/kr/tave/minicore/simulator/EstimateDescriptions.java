package kr.tave.minicore.simulator;

import kr.tave.minicore.simulator.EstimateCalculator.PlanPoint;
import kr.tave.minicore.simulator.EstimateCalculator.Point;

import java.math.BigDecimal;

/**
 * 시점별 설명 문장. 서버가 계산한 값만 끼워 넣는 고정 템플릿이다 (AI 아님).
 * 나중에 LLM으로 풀어쓰더라도 숫자가 다르면 이 문장을 쓴다.
 */
final class EstimateDescriptions {

    private static final String STANDARD = "표준형";
    private static final String HALF = "50%지급형";

    private EstimateDescriptions() {
    }

    static String of(Point p) {
        PlanPoint standard = p.standard();
        PlanPoint half = p.halfSurrender();
        String when = p.elapsedYears() + "년 후";
        if (standard.surrender().amount() != null && half.surrender().amount() != null) {
            if (standard.surrender().amount() == 0 && half.surrender().amount() == 0) {
                return when + " 해약하면 두 유형 모두 돌려받는 돈이 없어요.";
            }
            return when + " 해약하면 " + amountClause(STANDARD, standard) + " " + amountClause(HALF, half);
        }
        if (standard.surrender().rate() != null && half.surrender().rate() != null) {
            return "예시 조건에서는 " + when + " 해약하면 " + STANDARD + "은 낸 돈의 " + percent(standard.surrender().rate())
                    + ", " + HALF + "은 " + percent(half.surrender().rate()) + "를 돌려받아요. 내 조건의 실제 금액은 달라요.";
        }
        return "이 조건에 맞는 해약환급금 공시 예시가 없어요. " + when + "까지 내는 돈은 " + STANDARD + " "
                + won(standard.paidTotal()) + ", " + HALF + " " + won(half.paidTotal()) + "이에요.";
    }

    private static String amountClause(String name, PlanPoint plan) {
        long amount = plan.surrender().amount();
        long netCost = plan.paidTotal() - amount;
        if (amount == 0) {
            return name + "은 돌려받는 돈이 없어요.";
        }
        if (netCost == 0) {
            return name + "은 낸 돈만큼 돌려받아요.";
        }
        return name + "은 낸 돈보다 " + won(Math.abs(netCost)) + (netCost > 0 ? " 적게" : " 많이") + " 돌려받아요.";
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }

    private static String percent(BigDecimal rate) {
        return rate.toPlainString() + "%";
    }
}
