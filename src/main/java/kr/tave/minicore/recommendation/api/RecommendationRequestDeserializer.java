package kr.tave.minicore.recommendation.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.saved.port.*;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Set;

/** 문자열·실수 예산, 숫자 enum, 객체·배열을 조용히 다른 값으로 변환하지 않는다. */
public class RecommendationRequestDeserializer extends StdDeserializer<RecommendationRequest> {
    public RecommendationRequestDeserializer() { super(RecommendationRequest.class); }

    @Override
    public RecommendationRequest deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        JsonNode root = parser.getCodec().readTree(parser);
        try {
            object(root, Set.of("birthDate", "sex", "budgetWon", "purpose", "keepPlan", "health"));
            var budget = root.get("budgetWon");
            if (present(budget) && (!budget.isIntegralNumber() || !budget.canConvertToLong())) throw new IllegalArgumentException();
            HealthInfo health = null;
            var node = root.get("health");
            if (present(node)) {
                object(node, Set.of("medicalHistory", "familyHistoryDiabetes"));
                health = new HealthInfo(enumeration(node.get("medicalHistory"), HealthAnswer.class),
                        enumeration(node.get("familyHistoryDiabetes"), HealthAnswer.class));
            }
            String date = string(root.get("birthDate"));
            if (date != null && !date.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IllegalArgumentException();
            return new RecommendationRequest(date == null ? null : LocalDate.parse(date),
                    enumeration(root.get("sex"), Sex.class), present(budget) ? budget.longValue() : null,
                    enumeration(root.get("purpose"), Purpose.class), enumeration(root.get("keepPlan"), KeepPlan.class), health);
        } catch (RuntimeException invalid) {
            // 원인·원본 JSON은 예외에 넣지 않는다.
            return (RecommendationRequest) context.handleUnexpectedToken(RecommendationRequest.class, parser);
        }
    }

    private static void object(JsonNode node, Set<String> fields) {
        if (!node.isObject()) throw new IllegalArgumentException();
        node.fieldNames().forEachRemaining(name -> { if (!fields.contains(name)) throw new IllegalArgumentException(); });
    }
    private static boolean present(JsonNode node) { return node != null && !node.isNull(); }
    private static String string(JsonNode node) {
        if (!present(node)) return null;
        if (!node.isTextual()) throw new IllegalArgumentException();
        return node.textValue();
    }
    private static <E extends Enum<E>> E enumeration(JsonNode node, Class<E> type) {
        String value = string(node);
        return value == null ? null : Enum.valueOf(type, value);
    }
}
