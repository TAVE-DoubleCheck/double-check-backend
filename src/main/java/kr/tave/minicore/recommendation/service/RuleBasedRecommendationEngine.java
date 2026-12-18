package kr.tave.minicore.recommendation.service;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.quote.InsuranceAge;
import kr.tave.minicore.product.quote.QuoteService;
import kr.tave.minicore.product.quote.QuoteResult;
import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.api.RecommendationResult;
import kr.tave.minicore.recommendation.saved.port.HealthAnswer;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Component
public class RuleBasedRecommendationEngine implements RecommendationEngine {
    private static final Logger log = LoggerFactory.getLogger(RuleBasedRecommendationEngine.class);
    private static final List<Product> PRODUCTS = List.of(
            new Product("4008300", true, false, true), new Product("4008400", true, false, false),
            new Product("4008500", true, true, true), new Product("4008600", true, true, false),
            new Product("4007200", false, false, false));
    private final RecommendationRateRepository rates;
    private final QuoteService quotes;
    private final ClockService clock;

    public RuleBasedRecommendationEngine(RecommendationRateRepository rates, QuoteService quotes, ClockService clock) {
        this.rates = rates;
        this.quotes = quotes;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Calculation calculate(RecommendationRequest request) {
        var today = clock.today();
        int age = InsuranceAge.of(request.birthDate(), today);
        var candidates = new ArrayList<Candidate>();
        var excluded = new ArrayList<RecommendationResult.Excluded>();
        var notices = new ArrayList<String>(List.of("모의 서비스입니다", "추천 우선순위는 서비스 기준(단순화)입니다",
                "최소 가입금액·가능한 최장 납입기간 기준입니다. 하나로OK 80세납은 제외합니다",
                "해약 유형 비교는 공시 예시 조건 기준이며 개인별 유불리를 보장하지 않습니다"));
        for (Product product : PRODUCTS) {
            String term = product.wholeLife ? "99" : String.valueOf(80 - age);
            var available = rates.find(product.code, request.sex().code(), age, term, product.wholeLife, today);
            if (available.sexRows() == 0) {
                // 성별·나이·건강정보를 로그에 남기지 않는다. 데이터 문제를 가입 불가로 오인하지 않는다.
                log.warn("추천 상품 요율 데이터 없음: productCode={}", product.code);
                exclude(excluded, product.code, "EXCLUDED_DATA_UNAVAILABLE");
                notices.add(product.code + ": 요율 데이터가 없어 추천에서 제외했습니다");
                continue;
            }
            if (available.longestYears() == null) {
                exclude(excluded, product.code, "EXCLUDED_AGE");
                continue;
            }
            QuoteResult quote;
            try {
                quote = quotes.estimate(product.code, request.birthDate(), request.sex(), available.longestYears(), term,
                        product.wholeLife ? 10_000_000L : 5_000_000L);
            } catch (ApiException inconsistentData) {
                // 요율을 찾은 뒤 고정 계산 조건이 거절되면 사용자 입력 오류나 나이 제한으로 돌리지 않는다.
                if (List.of(ErrorCode.RATE_NOT_FOUND, ErrorCode.NO_EFFECTIVE_VERSION, ErrorCode.PRODUCT_NOT_FOUND,
                        ErrorCode.AMOUNT_NOT_UNIT_MULTIPLE, ErrorCode.AMOUNT_OUT_OF_RANGE).contains(inconsistentData.code())) {
                    log.warn("추천 상품 계산 기준 데이터 확인 필요: productCode={}, code={}", product.code, inconsistentData.code());
                    exclude(excluded, product.code, "EXCLUDED_DATA_UNAVAILABLE");
                    notices.add(product.code + ": 계산 기준 데이터가 불완전하여 추천에서 제외했습니다");
                    continue;
                }
                throw inconsistentData;
            }
            if (quote.monthlyPremium() > request.budgetWon()) {
                exclude(excluded, product.code, "EXCLUDED_BUDGET");
                continue;
            }
            var basis = new RecommendationResult.Basis(quote.versionId(), age, quote.amount(), quote.payTermYears(),
                    term, product.wholeLife ? null : 80, quote.isFullTermPay(), quote.businessDate());
            candidates.add(score(product, request, quote.monthlyPremium(), basis));
        }
        candidates.sort(Comparator.comparingInt(Candidate::score).reversed()
                .thenComparingLong(Candidate::premium).thenComparing(Candidate::code));
        var items = new ArrayList<RecommendationResult.Item>();
        for (Candidate c : candidates.stream().limit(3).toList()) {
            items.add(new RecommendationResult.Item(items.size() + 1, c.code, c.premium, c.codes, c.texts, null, c.basis));
        }
        if (candidates.stream().anyMatch(c -> c.code.equals("4007200"))) {
            notices.add("당뇨안심: 이미 당뇨 진단을 받은 경우 가입 대상이 아닐 수 있어요. 실제 가입 심사는 별도입니다");
        }
        if (familyHistory(request)) {
            // 추가 노출은 순위나 상위 3개 구성을 바꾸지 않는다.
            candidates.stream().filter(c -> c.code.equals("4007200")).findFirst().ifPresent(c ->
                    notices.add("추가 관심 보장: 당뇨안심(4007200), 월 " + c.premium
                            + "원. 가족력은 가입 가능 여부와 추천 순위에 반영하지 않습니다"));
        }
        return new Calculation("v0.1", items, excluded, notices);
    }

    private static Candidate score(Product product, RecommendationRequest request, long premium,
                                   RecommendationResult.Basis basis) {
        int score = 0;
        var codes = new ArrayList<String>();
        var texts = new ArrayList<String>();
        if (request.purpose() == Purpose.UNKNOWN) {
            reason(codes, texts, "PURPOSE_UNKNOWN", "가입 목적을 정하지 않아 여러 보장을 함께 보여 드려요");
        } else if (product.wholeLife && request.purpose() == Purpose.DEATH) {
            score++;
            reason(codes, texts, "PURPOSE_DEATH", "가족 대비 사망 보장을 원하셔서 종신보험을 우선해요");
        } else if (!product.wholeLife && request.purpose() == Purpose.DIABETES) {
            score++;
            reason(codes, texts, "PURPOSE_DIABETES", "당뇨 대비 보장을 원하셔서 당뇨안심보험을 우선해요");
        }
        if (product.wholeLife) {
            boolean simplified = request.health() != null && request.health().medicalHistory() == HealthAnswer.YES;
            if (product.simplified == simplified) {
                score++;
                if (simplified) reason(codes, texts, "SIGNUP_SIMPLIFIED", "병력이 있다면 간편가입을 검토해 보세요. 실제 가입 심사는 별도입니다");
                else reason(codes, texts, "SIGNUP_GENERAL", "병력이 없거나 입력하지 않아 일반가입을 우선해요");
            }
            if (request.keepPlan() == KeepPlan.UNKNOWN) {
                reason(codes, texts, "TYPE_UNKNOWN", "유지 계획이 미정이면 표준형과 50%지급형의 해약 손익을 비교해 보세요");
            } else if (request.keepPlan() == KeepPlan.KEEP_TO_END && product.half) {
                score++;
                reason(codes, texts, "TYPE_50_KEEP_TO_END", "끝까지 낼 계획이라 보험료가 낮은 50%지급형을 우선해요 (예시 조건 기준)");
            } else if (request.keepPlan() == KeepPlan.MAY_CANCEL && !product.half) {
                score++;
                reason(codes, texts, "TYPE_STANDARD_MAY_CANCEL", "중간에 해약할 수 있다면 해약환급금이 더 많은 표준형을 우선해요 (예시 조건 기준)");
            }
        } else if (familyHistory(request)) {
            reason(codes, texts, "FAMILY_HISTORY_DIABETES", "당뇨 가족력을 입력해 관심 보장으로 함께 보여 드려요. 순위에는 반영하지 않아요");
        }
        if (codes.isEmpty()) reason(codes, texts, "ELIGIBLE_WITHIN_BUDGET", "입력 조건과 월 예산 안에서 계산 가능한 상품이에요");
        return new Candidate(product.code, score, premium, codes, texts, basis);
    }

    private static boolean familyHistory(RecommendationRequest request) {
        return request.health() != null && request.health().familyHistoryDiabetes() == HealthAnswer.YES;
    }
    private static void reason(List<String> codes, List<String> texts, String code, String text) {
        codes.add(code); texts.add(text);
    }
    private static void exclude(List<RecommendationResult.Excluded> excluded, String code, String reason) {
        excluded.add(new RecommendationResult.Excluded(code, List.of(reason)));
    }
    private record Product(String code, boolean wholeLife, boolean simplified, boolean half) { }
    private record Candidate(String code, int score, long premium, List<String> codes, List<String> texts,
                             RecommendationResult.Basis basis) { }
}
