package kr.tave.minicore.recommendation.saved.port;

import java.time.LocalDate;
import java.util.List;

/**
 * 추천 계산(N4, 경진) 호출 약속. 추천 저장(N5, 건아)은 이 인터페이스만 본다.
 *
 * 입출력은 경진 님과 합의한 모양 (v0.5 N4 요청·응답과 같음, 2026-12-13 디스코드).
 * N4 서비스의 실제 패키지·클래스 이름이 정해지면, 그 서비스를 이 인터페이스에 연결하는 어댑터 1개만 추가한다
 * (예: {@code @Component class RecommendationCalculatorAdapter implements RecommendationCalculator}).
 * 그 전까지는 구현 빈이 없으므로 저장 API는 503 RECOMMENDATION_UNAVAILABLE을 돌려준다.
 */
public interface RecommendationCalculator {

    Result calculate(Request request);

    /** 저장할 때는 health를 항상 null로 부른다 (경진 님 요청: 저장 가능한 요청만, 건강정보 없이) */
    record Request(LocalDate birthDate, kr.tave.minicore.product.domain.Sex sex, long budgetWon,
                   Purpose purpose, KeepPlan keepPlan, HealthInfo health) {
    }

    record Result(String ruleVersion, boolean healthInfoUsed, boolean savable,
                  List<Item> items, List<Excluded> excluded) {
    }

    record Item(int rank, String productCode, Long monthlyPremium,
                List<String> reasonCodes, List<String> reasonTexts) {
    }

    record Excluded(String productCode, List<String> reasonCodes) {
    }
}
