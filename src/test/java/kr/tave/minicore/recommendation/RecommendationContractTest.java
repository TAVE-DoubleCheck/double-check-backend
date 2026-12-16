package kr.tave.minicore.recommendation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.recommendation.api.RecommendationRequest;
import kr.tave.minicore.recommendation.saved.RecommendationSaveProperties;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import kr.tave.minicore.recommendation.saved.service.HealthSavePolicy;
import kr.tave.minicore.recommendation.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;

class RecommendationContractTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(Base.class, RecommendationService.class);
    private final ObjectMapper json = JsonMapper.builder().findAndAddModules().build();

    @Configuration(proxyBeanMethods = false)
    static class Base {
        @Bean ClockService clock() { return () -> LocalDate.of(2026, 11, 27); }
        @Bean HealthSavePolicy healthPolicy() {
            return new HealthSavePolicy(new RecommendationSaveProperties(false));
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class WithEngine {
        @Bean RecommendationEngine engine() { return request -> RecommendationServiceTest.calculation(); }
    }

    @Test
    void missingEngineKeepsExistingN5UnavailableContract() {
        context.withUserConfiguration(RecommendationConfiguration.class).run(ctx -> {
            assertThat(ctx).hasSingleBean(RecommendationService.class);
            assertThat(ctx).doesNotHaveBean(RecommendationCalculator.class);
        });
    }

    @Test
    void engineEnablesAdapterAndPreservesSavedRecommendationFields() {
        context.withUserConfiguration(WithEngine.class, RecommendationConfiguration.class).run(ctx -> {
            assertThat(ctx).hasSingleBean(RecommendationCalculator.class);
            var request = json.readValue("""
                    {"birthDate":"1986-10-01","sex":"M","budgetWon":50000,
                     "purpose":"DEATH","keepPlan":"KEEP_TO_END"}
                    """, RecommendationRequest.class);
            var result = ctx.getBean(RecommendationCalculator.class).calculate(new RecommendationCalculator.Request(
                    request.birthDate(), request.sex(), request.budgetWon(), request.purpose(), request.keepPlan(), null));
            assertThat(result.ruleVersion()).isEqualTo("v0");
            assertThat(result.healthInfoUsed()).isFalse();
            assertThat(result.savable()).isTrue();
            assertThat(result.items().get(0)).isEqualTo(new RecommendationCalculator.Item(1, "4008400", 18_190L,
                    java.util.List.of("PURPOSE_DEATH"), java.util.List.of("사망 보장 목적")));
            assertThat(result.excluded().get(0).reasonCodes()).containsExactly("EXCLUDED_BUDGET");
            var response = ctx.getBean(RecommendationService.class).recommend(request);
            var tree = json.readTree(json.writeValueAsString(response));
            assertThat(tree.get("items").get(0).has("aiExplanation")).isTrue();
            assertThat(tree.get("items").get(0).get("aiExplanation").isNull()).isTrue();
            assertThat(tree.has("health")).isFalse();
        });
    }

    @Test
    void existingCalculatorIsNotReplacedByAdapter() {
        RecommendationCalculator existing = request -> null;
        context.withBean(RecommendationCalculator.class, () -> existing)
                .withUserConfiguration(WithEngine.class, RecommendationConfiguration.class).run(ctx -> {
                    assertThat(ctx).hasSingleBean(RecommendationCalculator.class);
                    assertThat(ctx.getBean(RecommendationCalculator.class)).isSameAs(existing);
                });
    }

    @Test
    void unsupportedEnumIsRejectedInsteadOfChangingMeaning() {
        assertThatThrownBy(() -> json.readValue("""
                {"birthDate":"1986-10-01","sex":"F","budgetWon":50000,
                 "purpose":"DEATH","keepPlan":"KEEP_TO_END"}
                """, RecommendationRequest.class)).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
}
