package kr.tave.minicore.recommendation.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kr.tave.minicore.recommendation.service.RecommendationService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/recommendations")
@Tag(name = "추천 계산")
public class RecommendationController {
    private final RecommendationService service;
    public RecommendationController(RecommendationService service) { this.service = service; }

    @PostMapping
    @Operation(summary = "조건별 추천 계산", description = "로그인 불필요. DB 저장 없이 상위 3개와 계산 기준을 반환")
    public ResponseEntity<RecommendationResult> recommend(@Valid @RequestBody RecommendationRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.recommend(request));
    }
}
