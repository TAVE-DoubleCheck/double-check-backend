package kr.tave.minicore.recommendation.saved;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * application.yml의 recommendation.save.*
 *
 * @param allowAllNotProvidedHealth 저장 요청의 health 값이 전부 NOT_PROVIDED일 때 허용할지.
 *                                  팀 기준 미확정(v0.5 8장 4번) → 기본 false = health 필드가 있으면 거절 (v0.5 N5 규칙)
 */
@ConfigurationProperties(prefix = "recommendation.save")
public record RecommendationSaveProperties(boolean allowAllNotProvidedHealth) {
}
