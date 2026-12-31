package kr.tave.minicore.claim.api;

// 새 파일 (#70): 계약 찾기 (API 15, 사망 청구 대리 접수 화면 ⑤-1). REST API v0.4 8장에서 BE C 담당.
//   계약 패키지(BE B)를 건드리지 않도록 청구 패키지에 둔다. /api/admin/** 라 ADMIN만.

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.claim.query.ClaimQueryService;
import kr.tave.minicore.claim.query.ClaimViews;
import kr.tave.minicore.common.web.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "청구 (직원)", description = "사망 청구 대리 접수·심사")
@RestController
@RequestMapping("/api/admin/contracts")
public class AdminContractSearchController {

    private final ClaimQueryService query;

    public AdminContractSearchController(ClaimQueryService query) {
        this.query = query;
    }

    @Operation(summary = "계약 찾기 (직원, 사망 청구 접수용)",
            description = "q = 계약번호(정확히 일치, 예 C-000001) 또는 피보험자 이름(부분 일치). 2글자 이상. "
                    + "한 페이지 최대 20건. hasActiveDeathClaim=true면 이미 사망 청구가 진행 중")
    @GetMapping
    public PageResponse<ClaimViews.ContractSearchItem> search(@RequestParam String q,
                                                              @RequestParam(defaultValue = "0") @Min(0) int page,
                                                              @RequestParam(defaultValue = "20") @Min(1) @Max(20) int size) {
        return query.searchContracts(q, page, size);
    }
}
