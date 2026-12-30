package kr.tave.minicore.compare;

import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.simulator.ExampleBasis;
import kr.tave.minicore.simulator.JoinType;
import kr.tave.minicore.simulator.SurrenderType;

import java.math.BigDecimal;
import java.util.List;

/**
 * 상품 비교 응답 (API v0.5 N3). columns는 요청한 codes 순서 그대로다.
 * 값이 없는 칸은 null로 내려가고 화면은 "—"로 표시한다 (null을 생략하지 않는다).
 */
public record CompareResponse(Condition condition, List<Column> columns, List<String> assumptions) {

    public record Condition(int insuranceAge, Sex sex, long amount, int payTermYears) {
    }

    /**
     * @param available          이 조건으로 보험료를 계산할 수 있는가. false면 monthlyPremium은 null
     * @param subscribable       가입 가능 상품인가 ([가입하기] 버튼). available과 별개다 (당뇨안심은 계산만 됨)
     * @param payTermOptions     이 나이·성별로 고를 수 있는 납입기간 (10·15·20·30 중)
     * @param premiumWaiver      보험료 납입면제 조건 문구 (보장 API 원문). 없으면 null
     * @param joinType           GENERAL(1종) / SIMPLIFIED(2종). 구분이 없는 상품은 null
     * @param surrenderType      STANDARD(표준형) / HALF(50%지급형). 구분이 없는 상품은 null
     */
    public record Column(
            String productCode,
            String productName,
            boolean available,
            UnavailableReason unavailableReason,
            String unavailableMessage,
            Long monthlyPremium,
            InsureTerm insureTerm,
            List<Integer> payTermOptions,
            List<String> coverages,
            String premiumWaiver,
            JoinType joinType,
            SurrenderType surrenderType,
            SurrenderRate surrenderRateAt10y,
            boolean simulationSupported,
            boolean subscribable) {
    }

    /** toAge는 만기 나이. 종신이면 null */
    public record InsureTerm(Type type, Integer toAge) {
        public enum Type { WHOLE_LIFE, TO_AGE }
    }

    /**
     * 10년 후 해약환급률(%). 상품요약서 예시 조건 기준이라 금액은 주지 않는다.
     * basis가 NOT_AVAILABLE이면 rate·exampleCondition은 null.
     */
    public record SurrenderRate(ExampleBasis basis, BigDecimal rate, ExampleCondition exampleCondition) {
    }

    public record ExampleCondition(String sex, int age, long amount, int payTermYears) {
    }

    public enum UnavailableReason {
        /** 비교를 지원하지 않는 상품 (만기형 하나로OK) */
        COMPARE_NOT_SUPPORTED,
        /** 오늘 유효한 상품 버전이 없음 */
        NO_EFFECTIVE_VERSION,
        /** 이 나이·성별로 가입할 수 있는 납입기간이 하나도 없음 */
        AGE_NOT_ALLOWED,
        /** 나이는 되지만 고른 납입기간이 안 됨 → payTermOptions를 안내 */
        PAY_TERM_NOT_AVAILABLE,
        /** 가입금액이 상품 한도 밖 */
        AMOUNT_OUT_OF_RANGE,
        /** 가입금액이 상품 가입 단위의 배수가 아님 */
        AMOUNT_NOT_UNIT_MULTIPLE
    }
}
