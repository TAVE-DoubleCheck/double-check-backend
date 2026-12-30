package kr.tave.minicore.compare;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.compare.CompareResponse.Column;
import kr.tave.minicore.compare.CompareResponse.InsureTerm;
import kr.tave.minicore.compare.CompareResponse.SurrenderRate;
import kr.tave.minicore.compare.CompareResponse.UnavailableReason;
import kr.tave.minicore.product.ProductProperties;
import kr.tave.minicore.product.domain.Coverage;
import kr.tave.minicore.product.domain.Product;
import kr.tave.minicore.product.domain.ProductVersion;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.product.quote.InsuranceAge;
import kr.tave.minicore.product.quote.QuoteResult;
import kr.tave.minicore.product.quote.QuoteService;
import kr.tave.minicore.product.repository.CoverageRepository;
import kr.tave.minicore.product.repository.PremiumRateRepository;
import kr.tave.minicore.product.repository.ProductRepository;
import kr.tave.minicore.product.repository.ProductVersionRepository;
import kr.tave.minicore.simulator.EstimateCalculator;
import kr.tave.minicore.simulator.ExampleBasis;
import kr.tave.minicore.simulator.SurrenderExampleRepository;
import kr.tave.minicore.simulator.SurrenderExampleRepository.ExampleSetRow;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 상품 2~3개를 같은 조건으로 비교한다 (API v0.5 N3). 읽기 전용.
 *
 * 월 보험료는 {@link QuoteService#estimate} 결과, 환급률은 {@link EstimateCalculator} 규칙을 그대로 쓴다
 * → 상세·시뮬레이션 화면과 같은 값이 나온다. 계산식을 여기에 다시 쓰지 않는다.
 *
 * 한 상품이 조건에 안 맞아도 전체를 오류로 끊지 않고 그 열만 available=false로 채운다.
 *
 * 주의: 이 클래스에 @Transactional을 붙이지 않는다. estimate가 던진 예외를 여기서 잡는데,
 * 바깥 트랜잭션이 있으면 그 예외가 트랜잭션을 rollback-only로 표시해 커밋 때 500이 난다.
 */
@Service
public class CompareService {

    static final int MIN_PRODUCTS = 2;
    static final int MAX_PRODUCTS = 3;

    /** 화면 선택지와 같은 납입기간. 80세납은 제외 (예상 계산·추천과 같은 범위) */
    private static final Set<Integer> SUPPORTED_PAY_TERMS = Set.of(10, 15, 20, 30);
    private static final int SURRENDER_YEARS = 10;

    /** 플러스보험기간은 서비스 범위에서 제외했다 (단순화) */
    private static final String PLUS_BENEFIT_PREFIX = "플러스";

    private final QuoteService quote;
    private final ProductRepository products;
    private final ProductVersionRepository versions;
    private final PremiumRateRepository rates;
    private final CoverageRepository coverages;
    private final SurrenderExampleRepository surrenderExamples;
    private final ProductProperties productProps;
    private final ClockService clock;

    public CompareService(QuoteService quote, ProductRepository products, ProductVersionRepository versions,
                          PremiumRateRepository rates, CoverageRepository coverages,
                          SurrenderExampleRepository surrenderExamples, ProductProperties productProps,
                          ClockService clock) {
        this.quote = quote;
        this.products = products;
        this.versions = versions;
        this.rates = rates;
        this.coverages = coverages;
        this.surrenderExamples = surrenderExamples;
        this.productProps = productProps;
        this.clock = clock;
    }

    public CompareResponse compare(List<String> codes, LocalDate birthDate, Sex sex, long amount, int payTermYears) {
        validate(codes, payTermYears);
        LocalDate today = clock.today();
        Input input = new Input(birthDate, sex, amount, payTermYears, InsuranceAge.of(birthDate, today), today);

        Set<String> assumptions = new LinkedHashSet<>();
        List<Column> columns = new ArrayList<>();
        for (String code : codes) {
            Product product = products.findById(code)
                    .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND, "상품코드 없음: " + code));
            columns.add(column(product, input, assumptions));
        }
        assumptions.add("해약환급률은 상품요약서 예시 조건 기준");
        return new CompareResponse(
                new CompareResponse.Condition(input.insuranceAge(), sex, amount, payTermYears),
                columns, List.copyOf(assumptions));
    }

    private static void validate(List<String> codes, int payTermYears) {
        if (codes.size() < MIN_PRODUCTS || codes.size() > MAX_PRODUCTS) {
            throw new ApiException(ErrorCode.COMPARE_COUNT_INVALID,
                    "비교할 상품은 " + MIN_PRODUCTS + "~" + MAX_PRODUCTS + "개여야 합니다: " + codes.size() + "개");
        }
        if (new HashSet<>(codes).size() != codes.size()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "같은 상품을 두 번 넣을 수 없습니다: " + codes);
        }
        if (!SUPPORTED_PAY_TERMS.contains(payTermYears)) {
            throw new ApiException(ErrorCode.PAY_TERM_NOT_SUPPORTED,
                    "10·15·20·30년납만 비교할 수 있습니다: " + payTermYears + "년납");
        }
    }

    private Column column(Product product, Input input, Set<String> assumptions) {
        String code = product.getProductCode();
        Optional<CompareProduct> spec = CompareProduct.of(code);
        if (spec.isEmpty()) {
            return emptyColumn(product, null, UnavailableReason.COMPARE_NOT_SUPPORTED, "비교를 지원하지 않는 상품입니다");
        }
        CompareProduct compare = spec.get();
        Optional<ProductVersion> version = versions.findEffective(code, input.today());
        if (version.isEmpty()) {
            return emptyColumn(product, compare, UnavailableReason.NO_EFFECTIVE_VERSION, "지금 판매 중인 버전이 없습니다");
        }

        long versionId = version.get().getId();
        String insureTermCode = compare.insureTermCode(input.insuranceAge());
        List<Integer> payTermOptions = rates.findPayTermYears(versionId, input.sex().code(),
                        (short) input.insuranceAge(), insureTermCode).stream()
                .map(Short::intValue).filter(SUPPORTED_PAY_TERMS::contains).toList();

        Long monthlyPremium = null;
        UnavailableReason reason = null;
        String message = null;
        try {
            QuoteResult result = quote.estimate(code, input.birthDate(), input.sex(), input.payTermYears(),
                    insureTermCode, input.amount());
            monthlyPremium = result.monthlyPremium();
            assumptions.addAll(result.assumptions());
        } catch (ApiException e) {
            reason = reasonOf(e, payTermOptions);
            message = e.getMessage();
        }

        List<Coverage> paragraphs = coverages.findByVersionIdOrderBySourceLineNo(versionId);
        return new Column(code, product.getShortName(), reason == null, reason, message, monthlyPremium,
                insureTermOf(compare), payTermOptions, benefitNames(paragraphs), premiumWaiver(paragraphs),
                compare.joinType(), compare.surrenderType(), surrenderRate(code, compare, input),
                compare.simulationSupported(), productProps.isSubscribable(code));
    }

    private Column emptyColumn(Product product, CompareProduct compare, UnavailableReason reason, String message) {
        return new Column(product.getProductCode(), product.getShortName(), false, reason, message, null,
                compare == null ? null : insureTermOf(compare), List.of(), List.of(), null,
                compare == null ? null : compare.joinType(), compare == null ? null : compare.surrenderType(),
                notAvailable(), compare != null && compare.simulationSupported(),
                productProps.isSubscribable(product.getProductCode()));
    }

    /** 상품 조건에 안 맞는 경우만 열로 표시한다. 그 밖의 예외는 입력 오류·서버 문제이므로 그대로 던진다. */
    private static UnavailableReason reasonOf(ApiException e, List<Integer> payTermOptions) {
        return switch (e.code()) {
            case RATE_NOT_FOUND -> payTermOptions.isEmpty()
                    ? UnavailableReason.AGE_NOT_ALLOWED : UnavailableReason.PAY_TERM_NOT_AVAILABLE;
            case AMOUNT_OUT_OF_RANGE -> UnavailableReason.AMOUNT_OUT_OF_RANGE;
            case AMOUNT_NOT_UNIT_MULTIPLE -> UnavailableReason.AMOUNT_NOT_UNIT_MULTIPLE;
            default -> throw e;
        };
    }

    private SurrenderRate surrenderRate(String code, CompareProduct compare, Input input) {
        Optional<ExampleSetRow> found = surrenderExamples.findByProductCode(code);
        if (found.isEmpty()) {
            return notAvailable();
        }
        ExampleSetRow example = found.get();
        // 만기형은 가입 나이가 다르면 보험기간도 달라져 환급률 곡선 자체가 달라진다 → 참고값으로도 주지 않는다
        if (!compare.wholeLife() && input.insuranceAge() != example.joinAge()) {
            return notAvailable();
        }
        EstimateCalculator.Surrender surrender = EstimateCalculator.surrenderAt(
                new EstimateCalculator.Condition(input.sex().code(), input.insuranceAge(), input.amount(),
                        input.payTermYears()),
                new EstimateCalculator.ExampleSet(example.sex(), example.joinAge(), example.sumInsuredWon(),
                        example.payTermYears(), example.rows()),
                SURRENDER_YEARS);
        if (surrender.rate() == null) {
            return notAvailable();
        }
        return new SurrenderRate(surrender.basis(), surrender.rate(), new CompareResponse.ExampleCondition(
                String.valueOf(example.sex()), example.joinAge(), example.sumInsuredWon(), example.payTermYears()));
    }

    private static SurrenderRate notAvailable() {
        return new SurrenderRate(ExampleBasis.NOT_AVAILABLE, null, null);
    }

    private static InsureTerm insureTermOf(CompareProduct compare) {
        return compare.wholeLife()
                ? new InsureTerm(InsureTerm.Type.WHOLE_LIFE, null)
                : new InsureTerm(InsureTerm.Type.TO_AGE, compare.toAge());
    }

    private static List<String> benefitNames(List<Coverage> paragraphs) {
        return paragraphs.stream()
                .filter(c -> !c.isNote())
                .map(Coverage::getBenefitName)
                .filter(name -> !name.startsWith(PLUS_BENEFIT_PREFIX))
                .distinct().toList();
    }

    private static String premiumWaiver(List<Coverage> paragraphs) {
        return paragraphs.stream()
                .filter(Coverage::isNote)
                .map(Coverage::getConditionText)
                .filter(text -> text.contains("납입을 면제"))
                .findFirst().orElse(null);
    }

    private record Input(LocalDate birthDate, Sex sex, long amount, int payTermYears, int insuranceAge,
                         LocalDate today) {
    }
}
