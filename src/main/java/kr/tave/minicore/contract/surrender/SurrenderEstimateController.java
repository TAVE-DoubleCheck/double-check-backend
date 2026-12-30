package kr.tave.minicore.contract.surrender;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kr.tave.minicore.auth.security.LoginUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "해약 예상", description = "내 계약을 지금·나중에 해약하면 얼마인지 (읽기 전용, 실제 해약 아님)")
@RestController
@RequestMapping("/api/contracts/{contractId}/surrender-estimate")
public class SurrenderEstimateController {

    private final SurrenderEstimateService service;

    public SurrenderEstimateController(SurrenderEstimateService service) {
        this.service = service;
    }

    @Operation(summary = "내 계약 해약 예상",
            description = "basis가 EXAMPLE_EXACT면 금액, REFERENCE_RATE면 참고 환급률만, NOT_AVAILABLE이면 예시 없음. "
                    + "남의 계약은 404. 보여 줄 수 없는 상태는 오류가 아니라 available=false")
    @GetMapping
    public SurrenderEstimateResponse estimate(@AuthenticationPrincipal LoginUser me, @PathVariable long contractId) {
        return service.estimate(me, contractId);
    }
}
