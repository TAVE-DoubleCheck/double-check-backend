package kr.tave.minicore.product.quote;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.ProductProperties;
import kr.tave.minicore.product.domain.PremiumRate;
import kr.tave.minicore.product.domain.PremiumRateId;
import kr.tave.minicore.product.domain.ProductVersion;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.product.repository.AgeRangeView;
import kr.tave.minicore.product.repository.PremiumRateRepository;
import kr.tave.minicore.product.repository.ProductRepository;
import kr.tave.minicore.product.repository.ProductVersionRepository;
import kr.tave.minicore.product.repository.SumInsuredLimitRepository;
import kr.tave.minicore.product.repository.SumInsuredLimitRepository.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 보험료 계산 (FE 미리보기 + BE B 가입 처리 공용).
 * 가입 처리는 이 결과의 versionId·monthlyPremium·insuranceAge를 그대로 계약에 고정한다.
 *
 * 진입점 2개:
 * - {@link #quote}: 가입 허용 상품(종신 4종)만. 상품 상세의 보험료 계산 API · 가입 처리 · 시뮬레이터가 쓴다
 * - {@link #estimate}: 가입 허용 여부를 보지 않고 계산만. 비교(N3) · 추천 계산(N4)이 쓴다 (예: 당뇨안심)
 * 계산 규칙(버전 · 가입금액 · 보험나이 · 요율)은 둘이 완전히 같다.
 */
@Service
@Transactional(readOnly = true)
public class QuoteService {

    /** FE가 화면에 표시하는 단순화·가정. 해소되면 여기서 지운다. */
    static final List<String> ASSUMPTIONS = List.of(
            "월납 기준 (확인 필요)",
            "고액계약 할인 미반영 (단순화)");

    private final ProductRepository products;
    private final ProductVersionRepository versions;
    private final PremiumRateRepository rates;
    private final ProductProperties productProps;
    private final QuoteProperties quoteProps;
    private final ClockService clock;
    private final SumInsuredLimitRepository limits;

    public QuoteService(ProductRepository products, ProductVersionRepository versions,
                        PremiumRateRepository rates, ProductProperties productProps,
                        QuoteProperties quoteProps, ClockService clock,
                        SumInsuredLimitRepository limits) {
        this.products = products;
        this.versions = versions;
        this.rates = rates;
        this.productProps = productProps;
        this.quoteProps = quoteProps;
        this.clock = clock;
        this.limits = limits;
    }

    /** 기존 시그니처 (BE B 호환). 납입년수 직접 지정 = FIXED_YEARS 플랜. */
    public QuoteResult quote(String productCode, LocalDate birthDate, Sex sex,
                             int payTermYears, String insureTermCode, long amount) {
        return quote(productCode, birthDate, sex, PayTermPlan.fixedYears(payTermYears), insureTermCode, amount);
    }

    public QuoteResult quote(String productCode, LocalDate birthDate, Sex sex,
                             PayTermPlan plan, String insureTermCode, long amount) {
        // 1. 상품
        requireProduct(productCode);

        // 2. 1단계 가입 허용 여부 (설계 리뷰 안건 2)
        if (!productProps.isSubscribable(productCode)) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_SUBSCRIBABLE, "1단계에서는 가입할 수 없는 상품입니다");
        }
        return calculate(productCode, birthDate, sex, plan, insureTermCode, amount);
    }

    /** 계산 전용, 납입년수 직접 지정 (FIXED_YEARS) */
    public QuoteResult estimate(String productCode, LocalDate birthDate, Sex sex,
                                int payTermYears, String insureTermCode, long amount) {
        return estimate(productCode, birthDate, sex, PayTermPlan.fixedYears(payTermYears), insureTermCode, amount);
    }

    /**
     * 계산 전용. 가입 허용 여부를 검사하지 않는다 → 이 결과로 가입시키면 안 된다 (가입은 {@link #quote}).
     * 비교(N3) · 추천 계산(N4)처럼 "가입 대상이 아닌 상품도 보험료는 보여 줘야 하는" 곳에서 쓴다.
     * 보험기간 코드(insureTermCode)는 "가입 후 N년"이다. 예: 당뇨안심 80세 만기 = 80 − 보험나이 (40세 → "40")
     */
    public QuoteResult estimate(String productCode, LocalDate birthDate, Sex sex,
                                PayTermPlan plan, String insureTermCode, long amount) {
        requireProduct(productCode);
        return calculate(productCode, birthDate, sex, plan, insureTermCode, amount);
    }

    private void requireProduct(String productCode) {
        products.findById(productCode)
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND,
                        "상품코드 없음: " + productCode));
    }

    private QuoteResult calculate(String productCode, LocalDate birthDate, Sex sex,
                                  PayTermPlan plan, String insureTermCode, long amount) {

        // 3. 업무 날짜 기준 유효 버전 (계약은 이 버전에 고정된다)
        LocalDate today = clock.today();
        ProductVersion version = versions.findEffective(productCode, today)
                .orElseThrow(() -> new ApiException(ErrorCode.NO_EFFECTIVE_VERSION,
                        "오늘(" + today + ") 유효한 상품 버전이 없습니다: " + productCode));

        // 4. 보험나이 (계약일 = 업무 날짜). 상품별 가입금액 한도가 나이 구간별이라 금액 검증보다 먼저 구한다
        int insuranceAge = InsuranceAge.of(birthDate, today);

        // 5. 납입 플랜 → 납입년수 (TO_AGE는 보험나이가 있어야 변환 가능)
        int payTermYears = resolvePayTermYears(plan, insuranceAge);

        // 6. 가입금액 검증 (단위 배수 → 범위)
        //    상품별 한도(sum_insured_limit)가 있으면 그것을, 없으면 공통 규칙(요율 기준단위 × 설정 배수)을 쓴다
        long unitAmountWon = unitAmountOf(version.getId());
        boolean productLimited = limits.hasLimits(productCode);
        if (productLimited) {
            Optional<Limit> limit = limits.find(productCode, insuranceAge);
            if (limit.isEmpty()) {
                // 한도 구간 밖 나이 = 가입 나이 밖. 요율 조회와 같은 이유 메시지를 준다
                throw rateNotFound(version.getId(), sex, insuranceAge, payTermYears, insureTermCode);
            }
            checkAmount(amount, limit.get().unitWon(), limit.get().minWon(), limit.get().maxWon(), "가입 단위");
        } else {
            checkAmount(amount, unitAmountWon, unitAmountWon * quoteProps.amountMinUnits(),
                    unitAmountWon * quoteProps.amountMaxUnits(), "기준단위금액");
        }

        // 7. 요율 1행
        PremiumRate rate = rates.findById(new PremiumRateId(
                        version.getId(), (short) insuranceAge, sex.code(), (short) payTermYears, insureTermCode))
                .orElseThrow(() -> rateNotFound(version.getId(), sex, insuranceAge, payTermYears, insureTermCode));

        // 8. 월 보험료
        //    상품별 한도의 가입 단위가 요율 기준단위보다 작으면(당뇨안심 500만 / 1,000만) 비례 계산
        long monthlyPremium = amount % rate.getUnitAmountWon() == 0
                ? PremiumCalculator.monthlyPremium(rate.getPremiumWon(), rate.getUnitAmountWon(), amount)
                : PremiumCalculator.proportional(rate.getPremiumWon(), rate.getUnitAmountWon(), amount);

        return new QuoteResult(productCode, version.getId(), version.getEffectiveFrom(),
                insuranceAge, sex, payTermYears, plan, rate.isFullTermPay(), insureTermCode,
                amount, rate.getUnitAmountWon(), rate.getPremiumWon(), monthlyPremium,
                today, ASSUMPTIONS);
    }

    private static void checkAmount(long amount, long unitWon, long minWon, long maxWon, String unitLabel) {
        if (amount % unitWon != 0) {
            throw new ApiException(ErrorCode.AMOUNT_NOT_UNIT_MULTIPLE,
                    "가입금액은 " + unitLabel + "(" + unitWon + "원)의 배수여야 합니다: " + amount);
        }
        if (amount < minWon || amount > maxWon) {
            throw new ApiException(ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "가입금액 범위(" + minWon + "~" + maxWon + "원) 밖: " + amount);
        }
    }

    /** TO_AGE 플랜은 납입년수 = toAge − 보험나이. 0 이하면 요율 조회 전에 실패시킨다. */
    private static int resolvePayTermYears(PayTermPlan plan, int insuranceAge) {
        if (plan.type() == PayTermPlan.Type.FIXED_YEARS) {
            return plan.years();
        }
        int years = plan.toAge() - insuranceAge;
        if (years <= 0) {
            throw new ApiException(ErrorCode.RATE_NOT_FOUND,
                    plan.toAge() + "세납은 " + plan.toAge() + "세 미만만 가입 가능");
        }
        return years;
    }

    /** 요율이 없는 이유를 메시지에 담는다: 나이 범위 밖인지, 조합이 없는 건지 */
    private ApiException rateNotFound(long versionId, Sex sex, int insuranceAge,
                                      int payTermYears, String insureTermCode) {
        AgeRangeView range = rates.findJoinAgeRange(versionId, sex.code());
        String reason;
        if (range.getMin() == null) {
            reason = "해당 성별의 요율이 없습니다";
        } else if (insuranceAge < range.getMin() || insuranceAge > range.getMax()) {
            reason = "보험나이 " + insuranceAge + "세는 가입 범위(" + range.getMin() + "~" + range.getMax() + "세) 밖";
        } else {
            reason = "납입기간·보험기간 조합이 없음 (납입 " + payTermYears + "년, 보험기간 코드 " + insureTermCode + ")";
        }
        return new ApiException(ErrorCode.RATE_NOT_FOUND, "해당 조건의 요율이 없습니다 (" + reason + ")");
    }

    /** 버전의 기준단위금액. 현재 데이터는 1,000만 원 1종류다 — 여러 개면 데이터 이상이므로 중단. */
    private long unitAmountOf(long versionId) {
        List<Long> units = rates.findDistinctUnitAmounts(versionId);
        if (units.size() != 1) {
            throw new IllegalStateException("기준단위금액이 1종류가 아님 (version " + versionId + "): " + units);
        }
        return units.get(0);
    }
}
