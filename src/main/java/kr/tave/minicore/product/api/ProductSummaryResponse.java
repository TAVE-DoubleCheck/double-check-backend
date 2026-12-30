package kr.tave.minicore.product.api;

import kr.tave.minicore.product.domain.InsureType;
import kr.tave.minicore.product.domain.ProductCategory;
import kr.tave.minicore.simulator.JoinType;
import kr.tave.minicore.simulator.SurrenderType;

import java.time.LocalDate;

/**
 * GET /api/products 응답 항목 (상품 카드).
 *
 * @param category            상품군. 분류 전이면 null
 * @param joinType            GENERAL(1종) / SIMPLIFIED(2종). 종신 4종만 값이 있고 나머지는 null
 * @param surrenderType       STANDARD(표준형) / HALF(50%지급형). 종신 4종만 값이 있고 나머지는 null
 * @param simulationSupported 보험 시뮬레이션(GET /api/simulator/estimate)을 쓸 수 있는 상품인가
 */
public record ProductSummaryResponse(
        String productCode,
        String shortName,
        String fullName,
        InsureType insureType,
        boolean subscribable,
        long versionId,
        LocalDate effectiveFrom,
        ProductCategory category,
        JoinType joinType,
        SurrenderType surrenderType,
        boolean simulationSupported) {
}
