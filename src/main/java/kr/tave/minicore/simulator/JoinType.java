package kr.tave.minicore.simulator;

import java.util.Arrays;
import java.util.Optional;

/**
 * 가입 종류 → 상품 코드 매핑 (명세 7장: 매핑은 한 곳에).
 * 코드는 보험료 API 상품코드(product.product_code)다. 약관코드 P4000xx 아님 — seed/product_seed.sql 참고.
 */
public enum JoinType {

    /** 1종(일반가입): 표준형 4008400(P400084) / 50%지급형 4008300(P400083) */
    GENERAL("4008400", "4008300"),

    /** 2종(간편가입): 표준형 4008600(P400086) / 50%지급형 4008500(P400085) */
    SIMPLIFIED("4008600", "4008500");

    private final String standardCode;
    private final String halfSurrenderCode;

    JoinType(String standardCode, String halfSurrenderCode) {
        this.standardCode = standardCode;
        this.halfSurrenderCode = halfSurrenderCode;
    }

    public String standardCode() {
        return standardCode;
    }

    public String halfSurrenderCode() {
        return halfSurrenderCode;
    }

    /** 상품코드 → 가입 종류. 종신 4종이 아니면 empty */
    public static Optional<JoinType> ofProductCode(String productCode) {
        return Arrays.stream(values())
                .filter(t -> t.standardCode.equals(productCode) || t.halfSurrenderCode.equals(productCode))
                .findFirst();
    }

    /** 상품코드 → 해약환급금 유형. 종신 4종이 아니면 empty */
    public static Optional<SurrenderType> surrenderTypeOf(String productCode) {
        return ofProductCode(productCode)
                .map(t -> t.standardCode.equals(productCode) ? SurrenderType.STANDARD : SurrenderType.HALF);
    }
}
