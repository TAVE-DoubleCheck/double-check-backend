package kr.tave.minicore.recommendation.saved.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.recommendation.saved.service.SavedRecommendationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

@Tag(name = "추천 저장", description = "맞춤 추천 결과 저장·목록·상세 (로그인 필요, 건강 정보는 저장하지 않음)")
@RestController
@RequestMapping("/api/me/recommendations")
public class SavedRecommendationController {

    private final SavedRecommendationService service;

    public SavedRecommendationController(SavedRecommendationService service) {
        this.service = service;
    }

    @Operation(summary = "추천 저장 (N5)",
            description = "추천 계산과 같은 입력을 보내면 서버가 다시 계산해서 저장합니다. "
                    + "health가 있으면 400 HEALTH_INFO_NOT_SAVABLE (FE는 health를 빼고 보냄). 같은 조건 두 번 저장 = 2건")
    @PostMapping
    public ResponseEntity<SavedRecommendationResponse> save(@AuthenticationPrincipal LoginUser me,
                                                            @Valid @RequestBody SaveRecommendationRequest req) {
        SavedRecommendationResponse res = service.save(me, req);
        return ResponseEntity.created(URI.create("/api/me/recommendations/" + res.id())).body(res);
    }

    @Operation(summary = "저장한 추천 목록 (N6)", description = "최근 저장 순. { items, page, size, total }")
    @GetMapping
    public PageResponse<SavedRecommendationSummary> list(@AuthenticationPrincipal LoginUser me,
                                                         @RequestParam(defaultValue = "0") @Min(0) int page,
                                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(me, page, size);
    }

    @Operation(summary = "저장한 추천 상세 (N7)", description = "저장 당시 입력 조건·ruleVersion·순위. 남의 추천은 404")
    @GetMapping("/{id}")
    public SavedRecommendationResponse detail(@AuthenticationPrincipal LoginUser me, @PathVariable long id) {
        return service.detail(me, id);
    }
}
