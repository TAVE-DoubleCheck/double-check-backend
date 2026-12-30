package kr.tave.minicore.product.api;

import kr.tave.minicore.product.domain.InsureType;
import kr.tave.minicore.product.domain.ProductCategory;
import kr.tave.minicore.simulator.JoinType;
import kr.tave.minicore.simulator.SurrenderType;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * GET /api/products/{code} 응답.
 *
 * @param category                  상품군. 분류 전이면 null
 * @param joinType                  GENERAL(1종) / SIMPLIFIED(2종). 종신 4종만 값이 있고 나머지는 null
 * @param surrenderType             STANDARD(표준형) / HALF(50%지급형). 종신 4종만 값이 있고 나머지는 null
 * @param simulationSupported       [보험 시뮬레이션 해보기] 버튼을 보여 줄 수 있는가
 * @param surrenderExampleAvailable 상품요약서의 해약환급금 예시표 데이터가 있는가
 * @param summaryAvailable          이 버전에 검수를 마친 약관 요약이 있는가 (있으면 GET .../summary 호출 가능)
 */
public record ProductDetailResponse(
        String productCode,
        String shortName,
        String fullName,
        String termsCode,
        InsureType insureType,
        boolean subscribable,
        VersionDto version,
        long unitAmountWon,
        AmountRange amountRange,
        /** 키: "M" / "W" */
        Map<String, AgeRange> joinAgeRange,
        /** 요율표에서 유도한 납입 플랜 (PayTermPlanAssembler). 상세 조합 56개 DISTINCT를 대체 */
        List<PayTermPlanDto> payTermPlans,
        List<String> insureTermCodes,
        String insureTermNote,
        List<CoverageDto> coverages,
        ProductCategory category,
        JoinType joinType,
        SurrenderType surrenderType,
        boolean simulationSupported,
        boolean surrenderExampleAvailable,
        boolean summaryAvailable) {

    public record VersionDto(long versionId, LocalDate effectiveFrom, LocalDate effectiveTo, String termsUrl) {
    }

    public record AmountRange(long minWon, long maxWon) {
    }

    public record AgeRange(int min, int max) {
    }

    /** type: FIXED_YEARS(years 사용) | TO_AGE(toAge 사용). joinAgeRange는 성별 키 "M"/"W" */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PayTermPlanDto(String type, Integer years, Integer toAge, Map<String, AgeRange> joinAgeRange) {
    }

    public record CoverageDto(int lineNo, String benefitName, String conditionText, boolean isNote) {
    }
}
