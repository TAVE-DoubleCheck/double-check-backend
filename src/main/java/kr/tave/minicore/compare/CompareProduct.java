package kr.tave.minicore.compare;

import kr.tave.minicore.simulator.JoinType;
import kr.tave.minicore.simulator.SurrenderType;

import java.util.Optional;

/**
 * 비교할 수 있는 상품과 상품별 고정 정보 (API v0.5 N3).
 * 종신 4종은 상품코드 매핑을 {@link JoinType} 한 곳에서 가져온다.
 *
 * @param toAge 만기 나이. 종신이면 null. 당뇨안심은 80세 만기로 고정 (추천 계산과 같은 기준, 단순화)
 */
record CompareProduct(JoinType joinType, SurrenderType surrenderType, Integer toAge) {

    private static final String WHOLE_LIFE_TERM_CODE = "99";
    private static final String DIABETES = "4007200";
    private static final int DIABETES_TO_AGE = 80;

    /** 비교 대상이 아닌 상품(만기형 하나로OK 4종 등)은 empty */
    static Optional<CompareProduct> of(String productCode) {
        for (JoinType type : JoinType.values()) {
            if (type.standardCode().equals(productCode)) {
                return Optional.of(new CompareProduct(type, SurrenderType.STANDARD, null));
            }
            if (type.halfSurrenderCode().equals(productCode)) {
                return Optional.of(new CompareProduct(type, SurrenderType.HALF, null));
            }
        }
        return DIABETES.equals(productCode)
                ? Optional.of(new CompareProduct(null, null, DIABETES_TO_AGE))
                : Optional.empty();
    }

    boolean wholeLife() {
        return toAge == null;
    }

    /** 요율표의 보험기간 코드. 종신 = 99, 만기형 = 만기까지 남은 연수 */
    String insureTermCode(int insuranceAge) {
        return wholeLife() ? WHOLE_LIFE_TERM_CODE : String.valueOf(toAge - insuranceAge);
    }

    /** 시뮬레이션(GET /api/simulator/estimate)은 종신 4종만 지원한다 */
    boolean simulationSupported() {
        return joinType != null;
    }
}
