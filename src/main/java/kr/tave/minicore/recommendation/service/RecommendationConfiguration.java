package kr.tave.minicore.recommendation.service;

import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

// 일반 구성·테스트 대체 빈 정의가 모두 준비된 뒤 조건을 검사한다.
@AutoConfiguration
public class RecommendationConfiguration {
    /** 엔진이 없을 때는 기존 N5의 503 동작을 유지하고, 가짜 계산 결과를 저장하지 않는다. */
    @Bean
    @ConditionalOnBean(RecommendationEngine.class)
    @ConditionalOnMissingBean(RecommendationCalculator.class)
    public RecommendationCalculator recommendationCalculator(RecommendationService service) {
        return new RecommendationCalculatorAdapter(service);
    }
}
