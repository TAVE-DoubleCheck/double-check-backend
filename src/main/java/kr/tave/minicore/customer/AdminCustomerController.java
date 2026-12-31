package kr.tave.minicore.customer;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.customer.CustomerViews.CustomerDetail;
import kr.tave.minicore.customer.CustomerViews.CustomerItem;
import kr.tave.minicore.customer.CustomerViews.CustomerLedger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// 인증과 ADMIN 권한은 SecurityConfig의 /api/admin/** 규칙에서 검사한다.
@Tag(name = "고객 관리 (직원)", description = "고객 목록·상세·장부 (읽기 전용)")
@RestController
@RequestMapping("/api/admin/customers")
public class AdminCustomerController {

    private final CustomerQueryService service;

    public AdminCustomerController(CustomerQueryService service) {
        this.service = service;
    }

    @Operation(summary = "고객 목록", description = "최근 가입 순. q = 이름 또는 이메일 일부 (없으면 전체). 직원 계정은 나오지 않습니다")
    @GetMapping
    public PageResponse<CustomerItem> list(@RequestParam(required = false) String q,
                                           @RequestParam(defaultValue = "0") @Min(0) int page,
                                           @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.list(q, page, size);
    }

    @Operation(summary = "고객 상세", description = "기본 정보 + 계약 전체 + 청구 전체. 없는 고객이면 404 CUSTOMER_NOT_FOUND")
    @GetMapping("/{customerId}")
    public CustomerDetail detail(@PathVariable long customerId) {
        return service.detail(customerId);
    }

    @Operation(summary = "고객 장부",
            description = "계약별로 납부·지급 원본 합과 장부 합을 비교하고, 장부 기록을 최신순으로 보여 줍니다. page·size는 entries에 적용")
    @GetMapping("/{customerId}/ledger")
    public CustomerLedger ledger(@PathVariable long customerId,
                                 @RequestParam(defaultValue = "0") @Min(0) int page,
                                 @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return service.ledger(customerId, page, size);
    }
}
