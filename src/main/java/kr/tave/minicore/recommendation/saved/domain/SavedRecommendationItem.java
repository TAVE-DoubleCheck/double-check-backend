package kr.tave.minicore.recommendation.saved.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;

import java.util.Arrays;
import java.util.List;

/** 저장한 추천의 순위 1줄 (V14 recommendation_item) */
@Entity
@Table(name = "recommendation_item")
public class SavedRecommendationItem {

    private static final String CODE_DELIMITER = ",";
    private static final String TEXT_DELIMITER = "\n";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "result_id", nullable = false, updatable = false)
    private SavedRecommendation result;

    /** 순위 1부터. 컬럼 이름 rank는 SQL 함수 이름과 겹쳐서 rank_no */
    @Column(name = "rank_no", nullable = false, updatable = false)
    private short rankNo;

    @Column(name = "product_code", nullable = false, updatable = false)
    private String productCode;

    @Column(name = "monthly_premium", updatable = false)
    private Long monthlyPremium;

    @Column(name = "reason_codes", nullable = false, updatable = false)
    private String reasonCodes;

    @Column(name = "reason_texts", updatable = false)
    private String reasonTexts;

    protected SavedRecommendationItem() {
    }

    SavedRecommendationItem(SavedRecommendation result, RecommendationCalculator.Item item) {
        this.result = result;
        this.rankNo = (short) item.rank();
        this.productCode = item.productCode();
        this.monthlyPremium = item.monthlyPremium();
        this.reasonCodes = join(item.reasonCodes(), CODE_DELIMITER);
        this.reasonTexts = item.reasonTexts() == null || item.reasonTexts().isEmpty()
                ? null : join(item.reasonTexts(), TEXT_DELIMITER);
    }

    private static String join(List<String> values, String delimiter) {
        return values == null ? "" : String.join(delimiter, values);
    }

    private static List<String> split(String value, String delimiter) {
        return value == null || value.isEmpty() ? List.of() : Arrays.asList(value.split(delimiter, -1));
    }

    public int getRank() {
        return rankNo;
    }

    public String getProductCode() {
        return productCode;
    }

    public Long getMonthlyPremium() {
        return monthlyPremium;
    }

    public List<String> getReasonCodes() {
        return split(reasonCodes, CODE_DELIMITER);
    }

    public List<String> getReasonTexts() {
        return split(reasonTexts, TEXT_DELIMITER);
    }
}
