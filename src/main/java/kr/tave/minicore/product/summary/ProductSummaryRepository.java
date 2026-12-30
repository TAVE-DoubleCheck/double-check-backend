package kr.tave.minicore.product.summary;

import kr.tave.minicore.product.summary.ProductSummaryResponse.Clause;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 약관 요약 조회 (V15). 읽기 전용이라 예시표와 같이 JdbcTemplate로 읽는다.
 * 모든 조회가 status = 'REVIEWED' 조건을 건다. 초안은 이 클래스로 읽을 방법이 없다.
 */
@Repository
public class ProductSummaryRepository {

    public record SummaryRow(long id, LocalDate reviewedAt, String oneLine) {
    }

    public record SectionRow(long id, SummarySectionType type, String title, List<String> items) {
    }

    private final JdbcTemplate jdbc;

    public ProductSummaryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean existsReviewed(long versionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM product_summary WHERE version_id = ? AND status = 'REVIEWED')",
                Boolean.class, versionId));
    }

    public Optional<SummaryRow> findReviewed(long versionId) {
        return jdbc.query("""
                        SELECT id, reviewed_at, one_line
                          FROM product_summary WHERE version_id = ? AND status = 'REVIEWED'""",
                (rs, i) -> new SummaryRow(rs.getLong("id"),
                        rs.getDate("reviewed_at").toLocalDate(), rs.getString("one_line")),
                versionId).stream().findFirst();
    }

    public List<SectionRow> findSections(long summaryId) {
        return jdbc.query("""
                        SELECT id, section_type, title, items
                          FROM product_summary_section WHERE summary_id = ? ORDER BY sort_order""",
                (rs, i) -> new SectionRow(rs.getLong("id"),
                        SummarySectionType.valueOf(rs.getString("section_type")),
                        rs.getString("title"), toList(rs.getArray("items"))),
                summaryId);
    }

    /** 섹션 id → 근거 조항 (섹션 안 순서대로) */
    public Map<Long, List<Clause>> findClausesBySection(long summaryId) {
        Map<Long, List<Clause>> bySection = new LinkedHashMap<>();
        jdbc.query("""
                        SELECT sc.section_id, c.clause_key, c.article_no, c.paragraph_no,
                               c.title, c.plain_summary, c.source_page
                          FROM product_summary_section s
                          JOIN product_summary_section_clause sc ON sc.section_id = s.id
                          JOIN policy_clause c ON c.clause_key = sc.clause_key
                         WHERE s.summary_id = ?
                         ORDER BY s.sort_order, sc.sort_order""",
                rs -> {
                    Integer article = (Integer) rs.getObject("article_no");
                    Integer paragraph = (Integer) rs.getObject("paragraph_no");
                    String title = rs.getString("title");
                    bySection.computeIfAbsent(rs.getLong("section_id"), k -> new ArrayList<>())
                            .add(new Clause(rs.getString("clause_key"), reference(article, paragraph, title),
                                    title, rs.getString("plain_summary"), rs.getInt("source_page")));
                },
                summaryId);
        return bySection;
    }

    /** 조·항 번호를 읽는 말로. 별표처럼 조 번호가 없으면 제목을 쓴다 */
    static String reference(Integer articleNo, Integer paragraphNo, String title) {
        if (articleNo == null) {
            return title;
        }
        return paragraphNo == null ? "제" + articleNo + "조" : "제" + articleNo + "조 제" + paragraphNo + "항";
    }

    private static List<String> toList(Array array) throws SQLException {
        return List.of((String[]) array.getArray());
    }
}
