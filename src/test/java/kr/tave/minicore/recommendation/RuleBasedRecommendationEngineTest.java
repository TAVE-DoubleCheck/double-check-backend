package kr.tave.minicore.recommendation;

import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.quote.*;
import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.saved.port.*;
import kr.tave.minicore.recommendation.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RuleBasedRecommendationEngineTest {
    private final RecommendationRateRepository rates = mock(RecommendationRateRepository.class);
    private final QuoteService quotes = mock(QuoteService.class);
    private final LocalDate today = LocalDate.of(2026, 10, 26);
    private final RuleBasedRecommendationEngine engine = new RuleBasedRecommendationEngine(rates, quotes, () -> today);

    @BeforeEach
    void setUp() {
        when(rates.find(anyString(), anyChar(), anyInt(), anyString(), anyBoolean(), any()))
                .thenReturn(new RecommendationRateRepository.Availability(100, 30));
        when(quotes.estimate(anyString(), any(), any(), anyInt(), anyString(), anyLong())).thenAnswer(invocation ->
                new QuoteResult(invocation.getArgument(0), 1, today, 40, Sex.M, invocation.getArgument(3),
                        PayTermPlan.fixedYears(invocation.getArgument(3)), false, invocation.getArgument(4),
                        invocation.getArgument(5), 10_000_000, 100, 100, today, List.of()));
    }

    @ParameterizedTest
    @CsvSource({
            "DEATH,KEEP_TO_END,4008300,4008400,4008500",
            "DEATH,MAY_CANCEL,4008400,4008300,4008600",
            "DEATH,UNKNOWN,4008300,4008400,4008500",
            "DIABETES,KEEP_TO_END,4008300,4007200,4008400",
            "DIABETES,MAY_CANCEL,4008400,4007200,4008300",
            "DIABETES,UNKNOWN,4007200,4008300,4008400",
            "UNKNOWN,KEEP_TO_END,4008300,4008400,4008500",
            "UNKNOWN,MAY_CANCEL,4008400,4008300,4008600",
            "UNKNOWN,UNKNOWN,4008300,4008400,4007200"})
    void matchesRuleCountThenPremiumThenCode(Purpose purpose, KeepPlan plan, String first, String second, String third) {
        var result = engine.calculate(request(purpose, plan, null, 50_000));
        assertThat(result.items()).extracting(i -> i.productCode()).containsExactly(first, second, third);
        assertThat(result.items()).extracting(i -> i.rank()).containsExactly(1, 2, 3);
    }

    @Test
    void medicalHistoryPrefersSimplifiedAndFamilyDoesNotChangeRank() {
        var health = new HealthInfo(HealthAnswer.YES, HealthAnswer.YES);
        var with = engine.calculate(request(Purpose.DEATH, KeepPlan.KEEP_TO_END, health, 50_000));
        assertThat(with.items().get(0).productCode()).isEqualTo("4008500");
        assertThat(with.items().get(0).reasonCodes()).contains("SIGNUP_SIMPLIFIED");
        var without = engine.calculate(request(Purpose.DEATH, KeepPlan.KEEP_TO_END,
                new HealthInfo(HealthAnswer.YES, HealthAnswer.NO), 50_000));
        assertThat(with.items()).extracting(i -> i.productCode())
                .containsExactlyElementsOf(without.items().stream().map(i -> i.productCode()).toList());
        assertThat(with.notices()).anyMatch(text -> text.contains("추가 관심 보장"));
    }

    @Test
    void exactBudgetIsIncludedButOneWonBelowIsExcluded() {
        assertThat(engine.calculate(request(Purpose.DEATH, KeepPlan.UNKNOWN, null, 100)).items()).hasSize(3);
        var result = engine.calculate(request(Purpose.DEATH, KeepPlan.UNKNOWN, null, 99));
        assertThat(result.items()).isEmpty();
        assertThat(result.excluded()).hasSize(5).allSatisfy(i -> assertThat(i.reasonCodes()).containsExactly("EXCLUDED_BUDGET"));
    }

    @Test
    void missingDataAndUnavailableAgeAreDifferentAndNeverQuoted() {
        when(rates.find(eq("4008300"), anyChar(), anyInt(), anyString(), anyBoolean(), any()))
                .thenReturn(new RecommendationRateRepository.Availability(0, null));
        when(rates.find(eq("4008400"), anyChar(), anyInt(), anyString(), anyBoolean(), any()))
                .thenReturn(new RecommendationRateRepository.Availability(100, null));
        var result = engine.calculate(request(Purpose.DEATH, KeepPlan.UNKNOWN, null, 50_000));
        assertThat(result.excluded().get(0).reasonCodes()).containsExactly("EXCLUDED_DATA_UNAVAILABLE");
        assertThat(result.excluded().get(1).reasonCodes()).containsExactly("EXCLUDED_AGE");
        verify(quotes, never()).estimate(eq("4008300"), any(), any(), anyInt(), anyString(), anyLong());
        verify(quotes, never()).estimate(eq("4008400"), any(), any(), anyInt(), anyString(), anyLong());
    }

    @Test
    void priceBreaksEqualScoresBeforeCode() {
        when(quotes.estimate(eq("4008300"), any(), any(), anyInt(), anyString(), anyLong()))
                .thenReturn(new QuoteResult("4008300", 1, today, 40, Sex.M, 30, PayTermPlan.fixedYears(30),
                        false, "99", 10_000_000, 10_000_000, 200, 200, today, List.of()));
        var result = engine.calculate(request(Purpose.UNKNOWN, KeepPlan.UNKNOWN, null, 50_000));
        assertThat(result.items().get(0).productCode()).isEqualTo("4008400");
        assertThat(result.items().get(1).productCode()).isEqualTo("4008300");
    }

    @Test
    void incompleteAmountReferenceIsNotAnAgeOrClientInputError() {
        when(quotes.estimate(eq("4007200"), any(), any(), anyInt(), anyString(), anyLong()))
                .thenThrow(new ApiException(ErrorCode.AMOUNT_NOT_UNIT_MULTIPLE, "server reference missing"));
        var result = engine.calculate(request(Purpose.DIABETES, KeepPlan.UNKNOWN, null, 50_000));
        assertThat(result.excluded()).singleElement().satisfies(i ->
                assertThat(i.reasonCodes()).containsExactly("EXCLUDED_DATA_UNAVAILABLE"));
    }

    private RecommendationRequest request(Purpose purpose, KeepPlan plan, HealthInfo health, long budget) {
        return new RecommendationRequest(today.minusYears(40), Sex.M, budget, purpose, plan, health);
    }
}
