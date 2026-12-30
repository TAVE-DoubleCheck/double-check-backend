package kr.tave.minicore.product.summary;

import java.time.LocalDate;
import java.util.List;

/**
 * GET /api/products/{productCode}/summary 응답 (API v0.5 N1).
 *
 * @param versionId  이 요약이 설명하는 상품 버전 (오늘 유효한 버전)
 * @param reviewedAt 검수일. 검수 완료본만 내려가므로 항상 있다
 * @param termsUrl   약관 원문 주소. 적재본에 없으면 null
 */
public record ProductSummaryResponse(
        String productCode,
        long versionId,
        LocalDate reviewedAt,
        String oneLine,
        List<Section> sections,
        String termsUrl) {

    /**
     * @param clauseIds 근거 조항 키 (policy_clause.clause_key). 예: ART28_1
     * @param clauses   같은 조항의 화면 표시용 정보. clauseIds와 순서가 같다
     */
    public record Section(SummarySectionType type, String title, List<String> items,
                          List<String> clauseIds, List<Clause> clauses) {
    }

    /**
     * @param reference    "제28조 제1항"처럼 읽는 조항 번호. 별표는 제목을 그대로 쓴다
     * @param plainSummary 조항을 쉽게 풀어 쓴 글
     * @param sourcePage   약관 PDF 쪽
     */
    public record Clause(String clauseId, String reference, String title, String plainSummary, int sourcePage) {
    }
}
