package kr.tave.minicore.recommendation.saved.port;

/**
 * 건강 정보 (민감정보). 추천 계산에만 쓰고 DB·로그에 남기지 않는다 (추천규칙 v0 2장).
 * toString()에 값을 찍지 않는다: 예외 메시지·로그에 실수로 섞여도 내용이 나가지 않게.
 */
public record HealthInfo(HealthAnswer medicalHistory, HealthAnswer familyHistoryDiabetes) {

    /** 하나라도 실제 답(YES/NO)이 있는가. 모두 NOT_PROVIDED·null이면 false */
    public boolean hasAnyAnswer() {
        return isAnswer(medicalHistory) || isAnswer(familyHistoryDiabetes);
    }

    private static boolean isAnswer(HealthAnswer a) {
        return a != null && a != HealthAnswer.NOT_PROVIDED;
    }

    @Override
    public String toString() {
        return "HealthInfo[***]";
    }
}
