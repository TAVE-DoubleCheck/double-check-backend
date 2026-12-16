package kr.tave.minicore.recommendation.saved.service;

import kr.tave.minicore.recommendation.saved.RecommendationSaveProperties;
import kr.tave.minicore.recommendation.saved.port.HealthInfo;
import org.springframework.stereotype.Component;

/**
 * 건강 정보가 들어온 추천을 저장할 수 있는지 판단하는 **유일한 곳**.
 * 팀 기준(v0.5 8장 4번: 전부 NOT_PROVIDED 허용 여부)이 정해지면 여기 설정 한 줄만 바꾼다.
 *
 * 저장 거부 이유: 순위·이유 코드만 저장해도 건강 정보가 역추적될 수 있다 (예: "2종 우선" → 병력 있음, 추천규칙 v0 2장)
 */
@Component
public class HealthSavePolicy {

    private final boolean allowAllNotProvided;

    public HealthSavePolicy(RecommendationSaveProperties properties) {
        this.allowAllNotProvided = properties.allowAllNotProvidedHealth();
    }

    public boolean isSavable(HealthInfo health) {
        if (health == null) {
            return true;
        }
        return allowAllNotProvided && !health.hasAnyAnswer();
    }
}
