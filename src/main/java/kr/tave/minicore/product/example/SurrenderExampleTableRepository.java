package kr.tave.minicore.product.example;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 예시표 화면용 조회 (V7). 시뮬레이터의 SurrenderExampleRepository는 계산에 쓰는 값만 읽으므로,
 * 보험기간·최저해약환급금·출처까지 필요한 이 화면은 따로 읽는다.
 */
@Repository
class SurrenderExampleTableRepository {

    record SetRow(String sex, int joinAge, long amount, int payTermYears, String insureTermCode,
                  BigDecimal assumedDisclosedRate, String sourceDoc, int sourcePage) {
    }

    record PointRow(int elapsedYears, long paidTotal, long minAmount, long amount) {
    }

    private final JdbcTemplate jdbc;

    SurrenderExampleTableRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<SetRow> findSet(String productCode) {
        return jdbc.query("""
                        SELECT sex, join_age, sum_insured_won, pay_term_years, insure_term_code,
                               assumed_disclosed_rate, source_doc, source_page
                          FROM surrender_example_set WHERE product_code = ?""",
                (rs, i) -> new SetRow(rs.getString("sex"), rs.getInt("join_age"), rs.getLong("sum_insured_won"),
                        rs.getInt("pay_term_years"), rs.getString("insure_term_code"),
                        rs.getBigDecimal("assumed_disclosed_rate"), rs.getString("source_doc"),
                        rs.getInt("source_page")),
                productCode).stream().findFirst();
    }

    List<PointRow> findPoints(String productCode) {
        return jdbc.query("""
                        SELECT elapsed_years, paid_premium_won, min_surrender_won, surrender_won
                          FROM surrender_example WHERE product_code = ? ORDER BY elapsed_years""",
                (rs, i) -> new PointRow(rs.getInt("elapsed_years"), rs.getLong("paid_premium_won"),
                        rs.getLong("min_surrender_won"), rs.getLong("surrender_won")),
                productCode);
    }
}
