package kr.tave.minicore.recommendation;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.api.RecommendationResult;
import kr.tave.minicore.recommendation.saved.RecommendationSaveProperties;
import kr.tave.minicore.recommendation.saved.port.*;
import kr.tave.minicore.recommendation.saved.service.HealthSavePolicy;
import kr.tave.minicore.recommendation.service.RecommendationEngine;
import kr.tave.minicore.recommendation.service.RecommendationService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecommendationServiceTest {
    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final LocalDate TODAY = LocalDate.of(2030, 1, 1);

    @AfterAll
    static void closeValidator() { VALIDATORS.close(); }

    private RecommendationService service(RecommendationEngine engine, boolean allowNotProvided) {
        var beans = new StaticListableBeanFactory();
        if (engine != null) beans.addBean("engine", engine);
        return new RecommendationService(VALIDATORS.getValidator(), () -> TODAY,
                new HealthSavePolicy(new RecommendationSaveProperties(allowNotProvided)),
                beans.getBeanProvider(RecommendationEngine.class));
    }

    static Stream<RecommendationRequest> invalidRequests() {
        LocalDate birth = LocalDate.of(1986, 10, 1);
        return Stream.of(null,
                new RecommendationRequest(null, Sex.M, 50_000L, Purpose.DEATH, KeepPlan.UNKNOWN, null),
                new RecommendationRequest(birth, null, 50_000L, Purpose.DEATH, KeepPlan.UNKNOWN, null),
                new RecommendationRequest(birth, Sex.M, null, Purpose.DEATH, KeepPlan.UNKNOWN, null),
                new RecommendationRequest(birth, Sex.M, 0L, Purpose.DEATH, KeepPlan.UNKNOWN, null),
                new RecommendationRequest(birth, Sex.M, -1L, Purpose.DEATH, KeepPlan.UNKNOWN, null),
                new RecommendationRequest(birth, Sex.M, 50_000L, null, KeepPlan.UNKNOWN, null),
                new RecommendationRequest(birth, Sex.M, 50_000L, Purpose.DEATH, null, null));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void validatesInternalCallsBeforeInvokingEngine(RecommendationRequest request) {
        var engine = mock(RecommendationEngine.class);
        assertThatThrownBy(() -> service(engine, false).recommend(request))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(engine);
    }

    @Test
    void usesBusinessDateInsteadOfWallClock() {
        var engine = mock(RecommendationEngine.class);
        when(engine.calculate(any())).thenReturn(calculation());
        // 실제 현재 날짜보다 뒤여도 업무 날짜 전이면 통과한다.
        var request = request(LocalDate.of(2029, 1, 1), null);
        assertThat(service(engine, false).recommend(request).items()).hasSize(1);
        assertThatThrownBy(() -> service(engine, false).recommend(request(TODAY.plusDays(1), null)))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo(ErrorCode.BIRTH_DATE_IN_FUTURE));
        verify(engine, times(1)).calculate(any());
    }

    @Test
    void unavailableEngineDoesNotFabricateAnEmptyRecommendation() {
        assertThatThrownBy(() -> service(null, false).recommend(request(TODAY.minusYears(40), null)))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.code()).isEqualTo(ErrorCode.RECOMMENDATION_UNAVAILABLE);
                    assertThat(error.code().status().value()).isEqualTo(503);
                });
    }

    @Test
    void healthFlagsUseExistingSavePolicyIncludingNoAnswers() {
        var engine = mock(RecommendationEngine.class);
        when(engine.calculate(any())).thenReturn(calculation());
        var service = service(engine, false);
        var without = service.recommend(request(TODAY.minusYears(40), null));
        assertThat(without.healthInfoUsed()).isFalse();
        assertThat(without.savable()).isTrue();
        var no = service.recommend(request(TODAY.minusYears(40), new HealthInfo(HealthAnswer.NO, null)));
        assertThat(no.healthInfoUsed()).isTrue();
        assertThat(no.savable()).isFalse();
        var blank = new HealthInfo(HealthAnswer.NOT_PROVIDED, HealthAnswer.NOT_PROVIDED);
        var strict = service.recommend(request(TODAY.minusYears(40), blank));
        assertThat(strict.healthInfoUsed()).isFalse();
        assertThat(strict.savable()).isFalse();
        assertThat(service(engine, true).recommend(request(TODAY.minusYears(40), blank)).savable()).isTrue();
    }

    @Test
    void returnsCalculatedFieldsWithoutAddingAssumedPremiumConditions() {
        var engine = mock(RecommendationEngine.class);
        when(engine.calculate(any())).thenReturn(calculation());
        var request = request(TODAY.minusYears(40), null);
        var result = service(engine, false).recommend(request);
        verify(engine).calculate(same(request));
        assertThat(result.ruleVersion()).isEqualTo("v0");
        assertThat(result.items().get(0).monthlyPremium()).isEqualTo(18_190);
        assertThat(result.items().get(0).aiExplanation()).isNull();
        assertThat(result.notices()).containsExactly("모의 서비스입니다");
    }

    @Test
    void requestAndResultStringsHideSensitiveValues() {
        var request = request(LocalDate.of(1986, 10, 1), new HealthInfo(HealthAnswer.YES, HealthAnswer.NO));
        assertThat(request.toString()).doesNotContain("1986", "YES", "NO", "50000");
        var engine = mock(RecommendationEngine.class);
        when(engine.calculate(any())).thenReturn(calculation());
        assertThat(service(engine, false).recommend(request).toString()).doesNotContain("4008400", "PURPOSE_DEATH");
    }

    private static RecommendationRequest request(LocalDate birth, HealthInfo health) {
        return new RecommendationRequest(birth, Sex.M, 50_000L, Purpose.DEATH, KeepPlan.KEEP_TO_END, health);
    }

    static RecommendationEngine.Calculation calculation() {
        return new RecommendationEngine.Calculation("v0",
                List.of(new RecommendationResult.Item(1, "4008400", 18_190,
                        List.of("PURPOSE_DEATH"), List.of("사망 보장 목적"), null)),
                List.of(new RecommendationResult.Excluded("4007200", List.of("EXCLUDED_BUDGET"))),
                List.of("모의 서비스입니다"));
    }
}
