package kr.tave.minicore.compare;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kr.tave.minicore.product.domain.Sex;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/** 상품 비교 (비로그인, 읽기 전용). 공개 경로는 SecurityConfig의 /api/products/** 에 포함된다. */
@Tag(name = "상품 비교", description = "상품 2~3개를 같은 조건으로 계산한 비교 표")
@RestController
@RequestMapping("/api/products/compare")
public class CompareController {

    private final CompareService compare;

    public CompareController(CompareService compare) {
        this.compare = compare;
    }

    @Operation(summary = "상품 비교",
            description = "codes는 쉼표로 2~3개 (예: 4008400,4008300). 조건에 안 맞는 상품은 오류가 아니라 "
                    + "available=false + unavailableReason으로 내려갑니다. 납입기간 10|15|20|30, 성별 M|W")
    @GetMapping
    public CompareResponse compare(
            @RequestParam List<String> codes,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate birthDate,
            @RequestParam Sex sex,
            @RequestParam long amount,
            @RequestParam int payTermYears) {
        return compare.compare(codes, birthDate, sex, amount, payTermYears);
    }
}
