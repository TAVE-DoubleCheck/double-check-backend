package kr.tave.minicore.recommendation.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

/** 유효 버전의 상품·성별 전체 데이터 유무와 추천 조건에 맞는 최장 납입기간을 구분한다. */
@Repository
public class RecommendationRateRepository {
    private final JdbcTemplate jdbc;
    public RecommendationRateRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Availability(long sexRows, Integer longestYears) { }

    public Availability find(String code, char sex, int age, String termCode, boolean wholeLife, LocalDate today) {
        return jdbc.queryForObject("""
                SELECT count(*) AS sex_rows,
                       max(r.pay_term_years) FILTER (
                           WHERE r.join_age = ? AND r.insure_term_code = ? AND r.pay_term_years > 0
                             AND (NOT ? OR r.pay_term_years IN (10,15,20,30))) AS longest_years
                  FROM premium_rate r JOIN product_version v ON v.id = r.version_id
                 WHERE v.product_code = ? AND r.sex = ?
                   AND v.effective_from <= ? AND (v.effective_to IS NULL OR v.effective_to >= ?)
                """, (rs, i) -> new Availability(rs.getLong("sex_rows"), (Integer) rs.getObject("longest_years", Integer.class)),
                age, termCode, wholeLife, code, String.valueOf(sex), today, today);
    }
}
