package kr.tave.minicore.product.example;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 해약환급금 예시표 (비로그인, 읽기 전용). 공개 경로는 SecurityConfig의 /api/products/** 에 포함된다. */
@Tag(name = "해약환급금 예시표", description = "상품요약서에 공시된 예시")
@RestController
@RequestMapping("/api/products/{productCode}/surrender-examples")
public class SurrenderExampleController {

    private final SurrenderExampleService examples;

    public SurrenderExampleController(SurrenderExampleService examples) {
        this.examples = examples;
    }

    @Operation(summary = "해약환급금 예시표",
            description = "상품요약서의 예시를 그대로 내려줍니다 (사용자 조건으로 계산하지 않음). "
                    + "예시표가 없는 상품은 404 SURRENDER_EXAMPLE_NOT_FOUND. "
                    + "상품 상세의 surrenderExampleAvailable이 true일 때만 호출하면 됩니다")
    @GetMapping
    public SurrenderExampleResponse examples(@PathVariable String productCode) {
        return examples.examples(productCode);
    }
}
