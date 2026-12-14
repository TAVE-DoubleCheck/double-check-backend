package kr.tave.minicore.clock.api;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.io.IOException;
import java.time.LocalDate;

public record ClockAdvanceRequest(
        @NotNull @Schema(description = "최초 조회한 업무 날짜. 재전송 시 같은 값을 사용한다.") LocalDate from,
        @Positive @Max(366) @JsonDeserialize(using = StrictInteger.class) Integer days,
        @Positive @Max(12) @JsonDeserialize(using = StrictInteger.class) Integer months
) {
    @AssertTrue(message = "days 또는 months 중 하나만 입력하세요")
    @JsonIgnore
    @Schema(hidden = true)
    public boolean isSingleUnit() {
        return (days == null) != (months == null);
    }

    /** 소수나 문자열을 정수로 조용히 변환하지 않는다. */
    public static class StrictInteger extends StdDeserializer<Integer> {
        public StrictInteger() { super(Integer.class); }

        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
                return (Integer) context.handleUnexpectedToken(Integer.class, parser);
            }
            return parser.getIntValue();
        }
    }
}
