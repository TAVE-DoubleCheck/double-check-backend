package kr.tave.minicore.product.summary;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.domain.ProductVersion;
import kr.tave.minicore.product.repository.ProductRepository;
import kr.tave.minicore.product.repository.ProductVersionRepository;
import kr.tave.minicore.product.summary.ProductSummaryRepository.SummaryRow;
import kr.tave.minicore.product.summary.ProductSummaryResponse.Clause;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 약관 요약 조회 (API v0.5 N1). 서버는 LLM을 부르지 않고, 검수를 마친 요약을 읽기만 한다.
 * 오늘 유효한 상품 버전의 요약을 준다. 버전이 바뀌면 그 버전의 검수 완료본이 생길 때까지 404다.
 */
@Service
@Transactional(readOnly = true)
public class ProductSummaryService {

    private final ProductRepository products;
    private final ProductVersionRepository versions;
    private final ProductSummaryRepository summaries;
    private final ClockService clock;

    public ProductSummaryService(ProductRepository products, ProductVersionRepository versions,
                                 ProductSummaryRepository summaries, ClockService clock) {
        this.products = products;
        this.versions = versions;
        this.summaries = summaries;
        this.clock = clock;
    }

    public ProductSummaryResponse summary(String productCode) {
        if (!products.existsById(productCode)) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND, "상품코드 없음: " + productCode);
        }
        LocalDate today = clock.today();
        ProductVersion version = versions.findEffective(productCode, today)
                .orElseThrow(() -> new ApiException(ErrorCode.NO_EFFECTIVE_VERSION,
                        "오늘(" + today + ") 유효한 상품 버전이 없습니다: " + productCode));

        SummaryRow summary = summaries.findReviewed(version.getId())
                .orElseThrow(() -> new ApiException(ErrorCode.SUMMARY_NOT_FOUND,
                        "검수를 마친 약관 요약이 없습니다: " + productCode));

        Map<Long, List<Clause>> clauses = summaries.findClausesBySection(summary.id());
        List<ProductSummaryResponse.Section> sections = summaries.findSections(summary.id()).stream()
                .map(s -> {
                    List<Clause> sectionClauses = clauses.getOrDefault(s.id(), List.of());
                    return new ProductSummaryResponse.Section(s.type(), s.title(), s.items(),
                            sectionClauses.stream().map(Clause::clauseId).toList(), sectionClauses);
                })
                .toList();

        return new ProductSummaryResponse(productCode, version.getId(), summary.reviewedAt(),
                summary.oneLine(), sections, version.getTermsUrl());
    }
}
