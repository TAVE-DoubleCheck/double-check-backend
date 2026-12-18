package kr.tave.minicore.product.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 주계약 가입금액 한도 (V10 sum_insured_limit, 사업방법서 "보험가입금액의 한도").
 * 수작업 입력 · 읽기 전용 표라 JPA 엔티티 없이 JdbcTemplate로 읽는다 (SurrenderExampleRepository와 같은 방식).
 * 한도 행이 없는 상품(하나로OK 등)은 기존 공통 규칙(quote.amount-*-units)을 그대로 쓴다.
 */
@Repository
public class SumInsuredLimitRepository {

    /** 나이 구간 하나의 한도. 금액은 원 단위 */
    public record Limit(int ageFrom, int ageTo, long minWon, long maxWon, long unitWon) {
    }

    private final JdbcTemplate jdbc;

    public SumInsuredLimitRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 이 상품에 한도 행이 하나라도 있는가 (있으면 상품별 한도를 적용) */
    public boolean hasLimits(String productCode) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sum_insured_limit WHERE product_code = ?", Integer.class, productCode);
        return n != null && n > 0;
    }

    /** 보험나이가 속한 구간의 한도. V10 제약(ex_sil_no_overlap)으로 최대 1행 */
    public Optional<Limit> find(String productCode, int insuranceAge) {
        List<Limit> rows = jdbc.query("""
                        SELECT age_from, age_to, min_won, max_won, unit_won
                          FROM sum_insured_limit
                         WHERE product_code = ? AND ? BETWEEN age_from AND age_to
                        """,
                (rs, i) -> new Limit(rs.getInt("age_from"), rs.getInt("age_to"),
                        rs.getLong("min_won"), rs.getLong("max_won"), rs.getLong("unit_won")),
                productCode, insuranceAge);
        return rows.stream().findFirst();
    }
}
