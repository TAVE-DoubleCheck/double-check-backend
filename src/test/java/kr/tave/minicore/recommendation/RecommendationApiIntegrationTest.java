package kr.tave.minicore.recommendation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.product.quote.QuoteService;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"ingest.run-on-startup=false", "ingest.service-key=test-key"})
@AutoConfigureMockMvc
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class RecommendationApiIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");
    @TestConfiguration
    static class FixedClock {
        @Bean @Primary ClockService fixedClock() { return () -> LocalDate.of(2026, 10, 26); }
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired QuoteService quotes;
    @Autowired JwtProvider jwt;
    @Autowired RecommendationCalculator calculator;

    @BeforeAll
    void seed() throws Exception {
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/product_seed.sql")), "/tmp/products.sql");
        var result = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-f", "/tmp/products.sql");
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        jdbc.update("""
                INSERT INTO sum_insured_limit(product_code, age_from, age_to, min_won, max_won, unit_won, source_doc, source_section)
                VALUES ('4007200',15,60,5000000,20000000,5000000,'test','3'),
                       ('4007200',61,65,5000000,10000000,5000000,'test','3')
                """);
    }

    private String body(String sex, String birth, String health) {
        return "{\"birthDate\":\"" + birth + "\",\"sex\":\"" + sex
                + "\",\"budgetWon\":50000,\"purpose\":\"DEATH\",\"keepPlan\":\"KEEP_TO_END\""
                + (health == null ? "" : ",\"health\":" + health) + "}";
    }
    private JsonNode calculate(String body) throws Exception {
        var result = mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    @ParameterizedTest @ValueSource(strings = {"M", "W"})
    void anonymousCalculationUsesRealRatesAndDisplaysBasisWithoutWriting(String sex) throws Exception {
        var before = jdbc.queryForMap("SELECT (SELECT count(*) FROM recommendation_result) AS r, (SELECT count(*) FROM ledger) AS l, (SELECT count(*) FROM premium_bill) AS b, (SELECT business_date FROM system_clock WHERE id=1) AS d");
        var result = calculate(body(sex, "1986-10-26", null));
        assertThat(result.path("ruleVersion").asText()).isEqualTo("v0.1");
        assertThat(result.path("savable").asBoolean()).isTrue();
        assertThat(result.path("healthInfoUsed").asBoolean()).isFalse();
        assertThat(result.path("items").size()).isEqualTo(3);
        assertThat(result.path("items").get(0).path("productCode").asText()).isEqualTo("4008300");
        for (var item : result.path("items")) {
            var basis = item.path("basis");
            assertThat(basis.path("amount").asLong()).isEqualTo(10_000_000);
            assertThat(basis.path("payTermYears").asInt()).isEqualTo(30);
            var quote = quotes.estimate(item.path("productCode").asText(), LocalDate.of(1986,10,26), Sex.valueOf(sex),
                    30, "99", 10_000_000);
            assertThat(item.path("monthlyPremium").asLong()).isEqualTo(quote.monthlyPremium());
            assertThat(item.path("aiExplanation").isNull()).isTrue();
        }
        assertThat(jdbc.queryForMap("SELECT (SELECT count(*) FROM recommendation_result) AS r, (SELECT count(*) FROM ledger) AS l, (SELECT count(*) FROM premium_bill) AS b, (SELECT business_date FROM system_clock WHERE id=1) AS d")).isEqualTo(before);
        assertThat(calculate(body(sex, "1986-10-26", null))).isEqualTo(result);
    }

    @Test
    void diabetesUsesFiveMillionAndAgeEightyMaturityWithLongestTerm() throws Exception {
        var result = calculate(body("W", "1986-10-26", null).replace("\"DEATH\"", "\"DIABETES\"").replace("\"KEEP_TO_END\"", "\"UNKNOWN\""));
        var item = result.path("items").get(0);
        assertThat(item.path("productCode").asText()).isEqualTo("4007200");
        assertThat(item.path("basis").path("amount").asLong()).isEqualTo(5_000_000);
        assertThat(item.path("basis").path("maturityAge").asInt()).isEqualTo(80);
        assertThat(item.path("basis").path("insureTermCode").asText()).isEqualTo("40");
        int years = jdbc.queryForObject("SELECT max(pay_term_years) FROM premium_rate r JOIN product_version v ON v.id=r.version_id WHERE v.product_code='4007200' AND sex='W' AND join_age=40 AND insure_term_code='40'", Integer.class);
        assertThat(item.path("basis").path("payTermYears").asInt()).isEqualTo(years);
        assertThat(item.path("monthlyPremium").asLong()).isEqualTo(quotes.estimate("4007200", LocalDate.of(1986,10,26), Sex.W, years, "40", 5_000_000).monthlyPremium());
    }

    @Test
    void fallsBackToShorterPeriodAndExcludesOnlyWhenNoneExists() throws Exception {
        var result = calculate(body("M", "1975-10-26", null));
        var first = result.path("items").get(0);
        assertThat(first.path("productCode").asText()).isEqualTo("4008300");
        assertThat(first.path("basis").path("payTermYears").asInt()).isEqualTo(20);
        var old = calculate(body("M", "1955-10-26", null));
        assertThat(old.path("items").isEmpty()).isTrue();
        assertThat(old.path("excluded").size()).isEqualTo(5);
        for (var excluded : old.path("excluded")) assertThat(excluded.path("reasonCodes").get(0).asText()).isEqualTo("EXCLUDED_AGE");
    }

    @Test @Transactional
    void absentSexDataIsDifferentFromAgeFailure(CapturedOutput output) throws Exception {
        jdbc.update("DELETE FROM premium_rate WHERE sex='W' AND version_id IN (SELECT id FROM product_version WHERE product_code='4008400')");
        var result = calculate(body("W", "1986-10-26", null));
        boolean found = false;
        for (var excluded : result.path("excluded")) if (excluded.path("productCode").asText().equals("4008400")) {
            assertThat(excluded.path("reasonCodes").get(0).asText()).isEqualTo("EXCLUDED_DATA_UNAVAILABLE");
            found = true;
        }
        assertThat(found).isTrue();
        assertThat(output.getAll()).contains("추천 상품 요율 데이터 없음: productCode=4008400");
    }

    @Test @Transactional
    void actualN5AdapterRecalculatesAndStoresOnlyWithoutHealth(CapturedOutput output) throws Exception {
        long user = jdbc.queryForObject("INSERT INTO users(email,password_hash,name,birth_date,sex,role) VALUES('n4-test@test.local','unused','test','1986-10-26','M','CUSTOMER') RETURNING id", Long.class);
        String token = jwt.issue(new LoginUser(user, "n4-test@test.local", Role.CUSTOMER));
        var input = body("M", "1986-10-26", null);
        var calculated = calculate(input);
        var response = mvc.perform(post("/api/me/recommendations").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.ruleVersion").value("v0.1")).andReturn();
        var saved = json.readTree(response.getResponse().getContentAsString());
        assertThat(saved.path("items").get(0).path("productCode")).isEqualTo(calculated.path("items").get(0).path("productCode"));
        assertThat(saved.path("items").get(0).path("monthlyPremium")).isEqualTo(calculated.path("items").get(0).path("monthlyPremium"));
        mvc.perform(post("/api/me/recommendations").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                        .content(body("M", "1986-10-26", "{\"medicalHistory\":\"YES\"}")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("HEALTH_INFO_NOT_SAVABLE"));
        mvc.perform(post("/api/me/recommendations").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                        .content(body("M", "1986-10-26", "{\"medicalHistory\":\"PRIVATE_SAVE_SENTINEL\"}")))
                .andExpect(status().isBadRequest());
        assertThat(output.getAll()).doesNotContain("PRIVATE_SAVE_SENTINEL");
    }

    @Test
    void healthIsUsedWithoutSavingAndWithoutEchoingSource(CapturedOutput output) throws Exception {
        var result = calculate(body("M", "1986-10-26", "{\"medicalHistory\":\"YES\",\"familyHistoryDiabetes\":\"YES\"}"));
        assertThat(result.path("healthInfoUsed").asBoolean()).isTrue();
        assertThat(result.path("savable").asBoolean()).isFalse();
        assertThat(result.toString()).doesNotContain("medicalHistory", "familyHistoryDiabetes");
        assertThat(output.getAll()).doesNotContain("medicalHistory", "familyHistoryDiabetes");
        var blank = calculate(body("M", "1986-10-26", "{\"medicalHistory\":\"NOT_PROVIDED\"}"));
        assertThat(blank.path("healthInfoUsed").asBoolean()).isFalse();
        assertThat(blank.path("savable").asBoolean()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.2", "\"50000\"", "9223372036854775808", "null"})
    void rejectsInvalidBudget(String budget) throws Exception {
        mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON)
                        .content(body("M", "1986-10-26", null).replace("50000", budget)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void malformedHealthNeverAppearsInResponseOrLog(CapturedOutput output) throws Exception {
        String sensitive = "PRIVATE_DIAGNOSIS_SENTINEL";
        var result = mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON)
                        .content(body("M", "1986-10-26", "{\"medicalHistory\":\"" + sensitive + "\"}")))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(sensitive);
        assertThat(output.getAll()).doesNotContain(sensitive);
        mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON)
                        .content(body("M", "1986-10-26", "{\"medicalHistory\":0}")))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"sex\":0}", "{\"purpose\":0}", "{\"health\":[]}",
            "{\"birthDate\":\"1986-1-1\"}", "{\"birthDate\":\"1986-02-30\"}",
            "{\"budgetWon\":1,\"budgetWon\":2}", "[]", "null"})
    void rejectsMalformedAndAmbiguousInput(String body) throws Exception {
        mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void futureBirthAndUnsupportedValuesAreRejected() throws Exception {
        mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON).content(body("M", "2027-01-01", null)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BIRTH_DATE_IN_FUTURE"));
        mvc.perform(post("/api/recommendations").contentType(MediaType.APPLICATION_JSON).content(body("F", "1986-10-26", null)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/me/recommendations").contentType(MediaType.APPLICATION_JSON).content(body("M", "1986-10-26", null)))
                .andExpect(status().isUnauthorized());
    }
}
