package kr.tave.minicore.recommendation.api;

import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.error.ErrorResponse;
import kr.tave.minicore.recommendation.saved.api.SavedRecommendationController;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 공통 파싱 오류 로그에 Jackson 메시지(건강정보 원문)가 전달되지 않게 한다. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {RecommendationController.class, SavedRecommendationController.class})
public class RecommendationExceptionHandler {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> invalidJson() {
        return ResponseEntity.badRequest().body(ErrorResponse.of(ErrorCode.VALIDATION_ERROR,
                "추천 요청 본문의 형식과 값을 확인하세요."));
    }
}
