package kr.tave.minicore.product.clause;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "약관 조항", description = "청구 결과의 근거 조항 (읽기 전용)")
@RestController
@RequestMapping("/api/policy-clauses")
public class PolicyClauseController {

    private final PolicyClauseService service;

    public PolicyClauseController(PolicyClauseService service) {
        this.service = service;
    }

    @Operation(summary = "약관 조항 조회",
            description = "eventCodes = 청구 응답의 eventCodes를 쉼표로 이어 보냅니다 (예: DEATH_PAID,CONTRACT_TERMINATED_BY_DEATH). "
                    + "요청한 순서대로 내려가며, 생략하면 전체. 없는 이름표가 있으면 404 CLAUSE_NOT_FOUND")
    @GetMapping
    public List<PolicyClauseResponse> clauses(@RequestParam(required = false) List<String> eventCodes) {
        return service.find(eventCodes);
    }
}
