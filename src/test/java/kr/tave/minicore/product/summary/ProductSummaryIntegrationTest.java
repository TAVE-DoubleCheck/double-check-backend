package kr.tave.minicore.product.summary;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.product.quote.QuoteService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 약관 요약(N1)을 실제 시드 위에서 검증한다. 전부 비로그인 호출.
 *
 * 핵심: 검수를 마친 요약만 화면에 나간다. 초안(DRAFT)은 404여야 하고,
 * 검수자·검수일 없이는 DB가 REVIEWED를 받아 주지 않아야 한다.
 * 테스트가 상태를 바꾸므로 끝날 때마다 초안으로 되돌린다.
 */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class ProductSummaryIntegrationTest {

    private static final String STANDARD_1 = "4008400";
    private static final List<String> SEEDED = List.of("4008400", "4008300", "4008600", "4008500");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        ClockService fixedClockService() {
            return () -> LocalDate.parse("2026-11-27");
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    QuoteService quotes;

    private static boolean seeded = false;

    @BeforeEach
    void loadSeed() throws Exception {
        if (seeded) {
            return;
        }
        for (String file : new String[] {"product_seed.sql", "reference_seed.sql", "summary_seed.sql"}) {
            postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/" + file)), "/tmp/" + file);
            var result = postgres.execInContainer(
                    "psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                    "-v", "ON_ERROR_STOP=1", "-f", "/tmp/" + file);
            assertThat(result.getExitCode()).as("%s 복원 실패: %s", file, result.getStderr()).isZero();
        }
        seeded = true;
        // 시드가 검수 완료(REVIEWED)로 바뀌어도 테스트는 항상 초안에서 시작한다
        backToDraft();
    }

    @AfterEach
    void backToDraft() {
        jdbc.update("DELETE FROM product_summary WHERE drafted_by = 'test'");
        jdbc.update("UPDATE product_summary SET status = 'DRAFT', reviewed_by = NULL, reviewed_at = NULL");
    }

    private void review(String productCode, String status) {
        int updated = jdbc.update("""
                UPDATE product_summary SET status = ?, reviewed_by = '검수자A, 검수자B', reviewed_at = DATE '2026-11-26'
                 WHERE version_id = (SELECT id FROM product_version WHERE product_code = ?)""", status, productCode);
        assertThat(updated).isEqualTo(1);
    }

    private long versionIdOf(String productCode) {
        return jdbc.queryForObject("SELECT id FROM product_version WHERE product_code = ?", Long.class, productCode);
    }

    // ---- 검수 전에는 나가지 않는다 ----

    @Test
    void 초안만_있으면_요약은_404이고_상세의_summaryAvailable은_false() throws Exception {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_summary WHERE status = 'DRAFT'", Integer.class))
                .isEqualTo(4);
        for (String code : SEEDED) {
            mvc.perform(get("/api/products/" + code + "/summary"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("SUMMARY_NOT_FOUND"));
            mvc.perform(get("/api/products/" + code))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.summaryAvailable").value(false));
        }
    }

    @Test
    void 반려된_요약도_나가지_않는다() throws Exception {
        review(STANDARD_1, "REJECTED");
        mvc.perform(get("/api/products/" + STANDARD_1 + "/summary"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUMMARY_NOT_FOUND"));
        mvc.perform(get("/api/products/" + STANDARD_1))
                .andExpect(jsonPath("$.summaryAvailable").value(false));
    }

    // ---- 검수를 마치면 나간다 ----

    @Test
    void 검수_완료본은_버전과_검수일과_섹션_다섯_개를_순서대로_내려준다() throws Exception {
        review(STANDARD_1, "REVIEWED");
        mvc.perform(get("/api/products/" + STANDARD_1 + "/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productCode").value(STANDARD_1))
                .andExpect(jsonPath("$.versionId").value(versionIdOf(STANDARD_1)))
                .andExpect(jsonPath("$.reviewedAt").value("2026-11-26"))
                .andExpect(jsonPath("$.oneLine", startsWith("사망하면 가입금액을 받는 종신보험이에요.")))
                .andExpect(jsonPath("$.termsUrl").isNotEmpty())
                .andExpect(jsonPath("$.sections[*].type",
                        contains("COVERAGE", "ELIGIBILITY", "PREMIUM_EXAMPLE", "SURRENDER_TYPE", "CAUTION")))
                .andExpect(jsonPath("$.sections[0].title").value("보장 내용"))
                .andExpect(jsonPath("$.sections[0].items", hasSize(5)))
                // 검수자 이름은 응답에 싣지 않는다
                .andExpect(jsonPath("$.reviewedBy").doesNotExist());
    }

    @Test
    void 근거_조항은_키와_읽는_번호와_쉬운_요약이_같은_순서로_실린다() throws Exception {
        review(STANDARD_1, "REVIEWED");
        mvc.perform(get("/api/products/" + STANDARD_1 + "/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sections[0].clauseIds", contains("ANNEX1", "ART4_5", "ART4_1")))
                .andExpect(jsonPath("$.sections[0].clauses[*].clauseId", contains("ANNEX1", "ART4_5", "ART4_1")))
                // 별표는 조 번호가 없어 제목을 그대로 쓴다
                .andExpect(jsonPath("$.sections[0].clauses[0].reference").value("별표1 보험금 지급기준표 (사망보험금)"))
                .andExpect(jsonPath("$.sections[0].clauses[1].reference").value("제4조 제5항"))
                .andExpect(jsonPath("$.sections[0].clauses[1].sourcePage").value(54))
                .andExpect(jsonPath("$.sections[0].clauses[1].plainSummary").isNotEmpty())
                // 사업방법서가 근거인 섹션은 약관 조항이 없다 → 빈 배열 (null 아님)
                .andExpect(jsonPath("$.sections[1].clauseIds", hasSize(0)))
                .andExpect(jsonPath("$.sections[1].clauses", hasSize(0)))
                .andExpect(jsonPath("$.sections[4].clauses[0].reference").value("제28조 제1항"))
                .andExpect(jsonPath("$.sections[4].clauses[1].reference").value("제5조"));
    }

    @Test
    void 검수_완료본이_있으면_상세의_summaryAvailable이_true로_바뀐다() throws Exception {
        review(STANDARD_1, "REVIEWED");
        mvc.perform(get("/api/products/" + STANDARD_1))
                .andExpect(jsonPath("$.summaryAvailable").value(true));
        // 다른 상품은 그대로
        mvc.perform(get("/api/products/4008300"))
                .andExpect(jsonPath("$.summaryAvailable").value(false));
    }

    // ---- 없는 것 ----

    @Test
    void 없는_상품은_404_PRODUCT_NOT_FOUND_요약이_없는_상품은_404_SUMMARY_NOT_FOUND() throws Exception {
        mvc.perform(get("/api/products/9999999/summary"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        // 당뇨안심·만기형은 요약을 쓰지 않았다
        for (String code : new String[] {"4007200", "4008700"}) {
            mvc.perform(get("/api/products/" + code + "/summary"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("SUMMARY_NOT_FOUND"));
        }
    }

    // ---- DB가 막는 것 ----

    @Test
    void 검수자와_검수일_없이는_REVIEWED가_될_수_없다() {
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE product_summary SET status = 'REVIEWED'
                 WHERE version_id = (SELECT id FROM product_version WHERE product_code = ?)""", STANDARD_1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE product_summary SET reviewed_by = '검수자A'
                 WHERE version_id = (SELECT id FROM product_version WHERE product_code = ?)""", STANDARD_1))
                .as("초안에 검수 기록만 남길 수도 없다")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 한_버전에_검수_완료본은_하나만_있을_수_있다() {
        review(STANDARD_1, "REVIEWED");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO product_summary (version_id, status, one_line, drafted_by, reviewed_by, reviewed_at)
                VALUES (?, 'REVIEWED', '두 번째 요약', 'test', '검수자A', DATE '2026-11-26')""",
                versionIdOf(STANDARD_1)))
                .isInstanceOf(DataIntegrityViolationException.class);
        // 초안은 더 있어도 된다
        assertThat(jdbc.update("""
                INSERT INTO product_summary (version_id, status, one_line, drafted_by)
                VALUES (?, 'DRAFT', '다시 쓴 초안', 'test')""", versionIdOf(STANDARD_1))).isEqualTo(1);
    }

    @Test
    void 약관_조항_표에_없는_조항은_근거로_달_수_없다() {
        Long sectionId = jdbc.queryForObject("""
                SELECT sec.id FROM product_summary_section sec
                  JOIN product_summary s ON s.id = sec.summary_id
                 WHERE s.version_id = ? AND sec.section_type = 'CAUTION'""", Long.class, versionIdOf(STANDARD_1));
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO product_summary_section_clause (section_id, clause_key, sort_order)
                VALUES (?, 'ART999_9', 9)""", sectionId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- 시드의 숫자가 계산값·공시값과 같은가 (검수 기준 1번을 자동으로) ----

    @Test
    void 시드의_보험료_예시는_요율표로_계산한_값과_같다() {
        for (String code : SEEDED) {
            long premium = quotes.estimate(code, LocalDate.parse("1986-10-01"), Sex.M, 30, "99", 10_000_000L)
                    .monthlyPremium();
            String first = jdbc.queryForObject("""
                    SELECT sec.items[1] FROM product_summary_section sec
                      JOIN product_summary s ON s.id = sec.summary_id
                     WHERE s.version_id = ? AND sec.section_type = 'PREMIUM_EXAMPLE'""",
                    String.class, versionIdOf(code));
            assertThat(first).as("상품 %s 보험료 예시", code)
                    .isEqualTo(String.format("남자 40세, 가입금액 1,000만 원, 30년납이면 월 %,d원이에요.", premium));
        }
    }

    @Test
    void 시드의_10년_환급률_예시는_예시표_값과_같다() {
        for (String code : SEEDED) {
            String rate = jdbc.queryForObject("""
                    SELECT to_char(round(surrender_won * 100.0 / paid_premium_won, 1), 'FM990.0')
                      FROM surrender_example WHERE product_code = ? AND elapsed_years = 10""", String.class, code);
            Integer page = jdbc.queryForObject(
                    "SELECT source_page FROM surrender_example_set WHERE product_code = ?", Integer.class, code);
            Integer matched = jdbc.queryForObject("""
                    SELECT count(*) FROM product_summary_section sec
                      JOIN product_summary s ON s.id = sec.summary_id, unnest(sec.items) AS item
                     WHERE s.version_id = ? AND sec.section_type = 'SURRENDER_TYPE' AND item = ?""",
                    Integer.class, versionIdOf(code),
                    "예시(남자 40세·1,000만 원·30년납): 10년 뒤에 해약하면 낸 돈의 " + rate
                            + "%를 돌려받아요. (상품요약서 " + page + "쪽)");
            assertThat(matched).as("상품 %s 환급률 예시 (%s%%, %d쪽)", code, rate, page).isEqualTo(1);
        }
    }
}
