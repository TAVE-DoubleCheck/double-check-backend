package kr.tave.minicore.product.clause;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** policy_clause 읽기 (V8). 데이터는 seed/reference_seed.sql */
@Repository
public class PolicyClauseRepository {

    private final JdbcTemplate jdbc;

    public PolicyClauseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 십여 건뿐이라 전부 읽는다. 약관 순서 (별표는 맨 뒤) */
    List<PolicyClauseResponse> findAll() {
        return jdbc.query("""
                SELECT event_code, clause_key, article_no, paragraph_no, title, plain_summary, original_text, source_page
                  FROM policy_clause
                 ORDER BY article_no NULLS LAST, paragraph_no NULLS LAST, clause_key""",
                (rs, i) -> new PolicyClauseResponse(rs.getString("event_code"), rs.getString("clause_key"),
                        reference((Integer) rs.getObject("article_no"), (Integer) rs.getObject("paragraph_no"),
                                rs.getString("title")),
                        rs.getString("title"), rs.getString("plain_summary"), rs.getString("original_text"),
                        rs.getInt("source_page")));
    }

    /** 조·항 번호를 읽는 말로. 별표처럼 조 번호가 없으면 제목을 쓴다 */
    public static String reference(Integer articleNo, Integer paragraphNo, String title) {
        if (articleNo == null) {
            return title;
        }
        return paragraphNo == null ? "제" + articleNo + "조" : "제" + articleNo + "조 제" + paragraphNo + "항";
    }
}
