package kr.tave.minicore.product.summary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 약관 요약 (비로그인, 읽기 전용). 공개 경로는 SecurityConfig의 /api/products/** 에 포함된다. */
@Tag(name = "약관 요약", description = "검수를 마친 약관 요약")
@RestController
@RequestMapping("/api/products/{productCode}/summary")
public class ProductSummaryController {

    private final ProductSummaryService summaries;

    public ProductSummaryController(ProductSummaryService summaries) {
        this.summaries = summaries;
    }

    @Operation(summary = "약관 요약",
            description = "오늘 유효한 상품 버전의 요약 중 검수 완료본만 내려줍니다. "
                    + "초안만 있거나 요약이 없으면 404 SUMMARY_NOT_FOUND. "
                    + "상품 상세의 summaryAvailable이 true일 때만 호출하면 됩니다")
    @GetMapping
    public ProductSummaryResponse summary(@PathVariable String productCode) {
        return summaries.summary(productCode);
    }
}
