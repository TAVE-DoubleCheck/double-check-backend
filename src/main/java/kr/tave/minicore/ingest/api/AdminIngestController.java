package kr.tave.minicore.ingest.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.ingest.IngestRunService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

// 인증과 ADMIN 권한은 SecurityConfig의 /api/admin/** 규칙에서 검사한다.
@Tag(name = "상품 데이터 적재 (직원)", description = "공공 API → 상품·요율·보장 갱신")
@RestController
@RequestMapping("/api/admin/ingest")
public class AdminIngestController {

    private final IngestRunService service;

    public AdminIngestController(IngestRunService service) {
        this.service = service;
    }

    @Operation(summary = "적재 실행",
            description = "몇 분 걸리므로 시작만 하고 바로 202로 응답합니다. 결과는 GET /api/admin/ingest/logs로 확인. "
                    + "이미 실행 중이면 409 INGEST_ALREADY_RUNNING. 다시 실행해도 데이터가 중복되지 않습니다")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public IngestRunResponse start(@AuthenticationPrincipal LoginUser staff) {
        return service.startManual(staff.id());
    }

    @Operation(summary = "적재 이력", description = "최신순. 실행 중이면 apis[].callCount가 늘어나는 것으로 진행 상황을 볼 수 있습니다")
    @GetMapping("/logs")
    public PageResponse<IngestRunResponse> logs(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.history(page, size);
    }
}
