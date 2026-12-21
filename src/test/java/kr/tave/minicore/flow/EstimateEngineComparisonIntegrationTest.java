package kr.tave.minicore.flow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kr.tave.minicore.daily.DailyWorkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입 시 예상값을 한 번 저장하고 실제 엔진을 하루씩 실행한 결과와 대조한다. */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false", "ingest.service-key=test-key", "auth.admin.enabled=false"
})
@AutoConfigureMockMvc
@Testcontainers
class EstimateEngineComparisonIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DailyWorkService daily;

    @Test
    void bothPlansMatchEveryTenYearPaymentCheckpointAndStopBillingAfterPaidUp() throws Exception {
        for (String file : List.of("product_seed.sql", "reference_seed.sql")) {
            postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed", file)), "/tmp/" + file);
            var result = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                    "-v", "ON_ERROR_STOP=1", "-f", "/tmp/" + file);
            assertThat(result.getExitCode()).as("%s 복원: %s", file, result.getStderr()).isZero();
        }
        LocalDate initial = jdbc.queryForObject("SELECT business_date FROM system_clock WHERE id=1", LocalDate.class);
        LocalDate base = LocalDate.of(Math.max(initial.getYear(), 2026) + 1, 1, 31);
        // 계약 생성 전 초기 날짜만 앞으로 설정한다. 이후에는 실제 하루 처리 엔진만 사용한다.
        jdbc.update("UPDATE system_clock SET business_date=? WHERE id=1", base);
        LocalDate birth = base.minusYears(40);

        Map<String, Object> beforeEstimate = databaseSnapshot();
        JsonNode estimate = call(get("/api/simulator/estimate").param("joinType", "GENERAL")
                .param("birthDate", birth.toString()).param("sex", "M")
                .param("payTermYears", "10").param("amount", "10000000"), null, 200);
        assertThat(databaseSnapshot()).as("예상 조회는 날짜와 업무 데이터를 바꾸지 않음").isEqualTo(beforeEstimate);
        assertThat(estimate.required("basisDate").asText()).isEqualTo(base.toString());
        assertThat(estimate.required("insuranceAge").asInt()).isEqualTo(40);
        assertThat(estimate.required("points").size()).isEqualTo(5);
        assertThat(estimate.required("plans").required("standard").required("productCode").asText()).isEqualTo("4008400");
        assertThat(estimate.required("plans").required("halfSurrender").required("productCode").asText()).isEqualTo("4008300");

        String email = "estimate-engine@test.local";
        String password = "estimate-engine-password-1234";
        call(post("/api/auth/signup").content(body(Map.of("email", email, "password", password,
                "name", "대조고객", "birthDate", birth, "sex", "M"))), null, 201);
        JsonNode login = call(post("/api/auth/login").content(body(Map.of("email", email, "password", password))), null, 200);
        String token = login.required("accessToken").asText();
        assertThat(token).isNotBlank();

        List<Plan> plans = new ArrayList<>();
        for (String key : List.of("standard", "halfSurrender")) {
            JsonNode projectedPlan = estimate.required("plans").required(key);
            String code = projectedPlan.required("productCode").asText();
            long monthly = projectedPlan.required("monthlyPremium").asLong();
            JsonNode quote = call(get("/api/products/{code}/quote", code).param("birthDate", birth.toString())
                    .param("sex", "M").param("payTermYears", "10").param("insureTermCode", "99")
                    .param("amount", "10000000"), null, 200);
            assertThat(quote.required("monthlyPremium").asLong()).isEqualTo(monthly);
            JsonNode applied = call(post("/api/contracts").content(body(Map.of(
                    "productCode", code, "amount", 10_000_000, "payTermYears", 10, "insureTermCode", "99",
                    "beneficiaryName", "수익자", "beneficiaryRelation", "SPOUSE",
                    "expectedVersionId", quote.required("versionId").asLong(), "expectedMonthlyPremium", monthly))), token, 201);
            long contract = applied.required("contractId").asLong();
            long bill = applied.required("firstBill").required("billId").asLong();
            call(post("/api/bills/{id}/pay", bill), token, 200);
            call(patch("/api/contracts/{id}/auto-debit", contract).content(body(Map.of("enabled", true))), token, 200);
            plans.add(new Plan(key, contract, monthly));
            assertTotals(plans.get(plans.size() - 1), 1, "ACTIVE");
        }

        int[] checkpointYears = {1, 3, 5, 7, 10};
        for (int i = 0; i < checkpointYears.length; i++) {
            int years = checkpointYears[i];
            JsonNode projectedPoint = estimate.required("points").get(i);
            assertThat(projectedPoint.required("elapsedYears").asInt()).isEqualTo(years);
            LocalDate cutoff = base.plusYears(years).minusDays(1);
            daily.advanceTo(cutoff);
            assertThat(jdbc.queryForObject("SELECT business_date FROM system_clock WHERE id=1", LocalDate.class)).isEqualTo(cutoff);
            for (Plan plan : plans) {
                JsonNode expected = projectedPoint.required(plan.key());
                Map<String, Object> actual = assertTotals(plan, years * 12, years == 10 ? "PAID_UP" : "ACTIVE");
                assertThat(number(actual, "paid_total")).as("%s %d년 예상=실제 납입", plan.key(), years)
                        .isEqualTo(expected.required("paidTotal").asLong());
                assertThat(number(actual, "ledger_total")).as("%s %d년 예상=ledger", plan.key(), years)
                        .isEqualTo(expected.required("paidTotal").asLong());
                long remaining = (120 - number(actual, "paid_count")) * plan.monthly();
                assertThat(remaining).as("%s %d년 남은 납입액", plan.key(), years)
                        .isEqualTo(expected.required("remainingTotal").asLong());
                assertThat(projectedPoint.required("paidUp").asBoolean()).isEqualTo("PAID_UP".equals(actual.get("status")));
                assertThat(actual.get("last_paid_on").toString()).isEqualTo(base.plusMonths(years * 12L - 1).toString());
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_run WHERE status <> 'BALANCED'", Long.class)).isZero();

            if (years == 1) {
                // 1년치(12회)와 1주년 당일 자동이체 후(13회)를 혼동하지 않는다.
                daily.advanceTo(base.plusYears(1));
                for (Plan plan : plans) {
                    assertTotals(plan, 13, "ACTIVE");
                    assertThat(jdbc.queryForObject("SELECT due_date FROM premium_bill WHERE contract_id=? AND installment_no=2",
                            LocalDate.class, plan.contract())).isEqualTo(base.plusMonths(1));
                    assertThat(jdbc.queryForObject("SELECT due_date FROM premium_bill WHERE contract_id=? AND installment_no=3",
                            LocalDate.class, plan.contract())).isEqualTo(base.plusMonths(2));
                }
            }
        }

        // 완납 뒤에도 하루씩 처리하지만 121회차 청구나 추가 입금은 생기지 않아야 한다.
        LocalDate afterPaidUp = base.plusYears(10).plusMonths(1);
        daily.advanceTo(afterPaidUp);
        for (Plan plan : plans) {
            assertTotals(plan, 120, "PAID_UP");
            assertThat(jdbc.queryForObject("SELECT occurred_on FROM contract_history WHERE contract_id=? AND to_status='PAID_UP'",
                    LocalDate.class, plan.contract())).isEqualTo(base.plusMonths(119));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE status='SUCCEEDED'", Long.class))
                .isEqualTo(ChronoUnit.DAYS.between(base, afterPaidUp));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE status='FAILED'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_issue", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_run WHERE status<>'BALANCED'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger", Long.class)).isEqualTo(240);
    }

    private Map<String, Object> assertTotals(Plan plan, int installments, String status) {
        Map<String, Object> actual = jdbc.queryForMap("""
                SELECT c.status, c.monthly_premium,
                       (SELECT count(*) FROM premium_bill b WHERE b.contract_id=c.id) AS bill_count,
                       (SELECT count(*) FROM premium_bill b WHERE b.contract_id=c.id AND b.status='PAID') AS paid_count,
                       (SELECT coalesce(sum(b.amount),0)::bigint FROM premium_bill b WHERE b.contract_id=c.id AND b.status='PAID') AS paid_total,
                       (SELECT max(b.paid_on) FROM premium_bill b WHERE b.contract_id=c.id) AS last_paid_on,
                       (SELECT count(*) FROM ledger l WHERE l.contract_id=c.id) AS ledger_count,
                       (SELECT coalesce(sum(l.amount),0)::bigint FROM ledger l WHERE l.contract_id=c.id AND l.type='PREMIUM_IN') AS ledger_total,
                       (SELECT count(*) FROM premium_bill b JOIN ledger l ON l.premium_bill_id=b.id
                         WHERE b.contract_id=c.id AND l.contract_id=b.contract_id AND l.amount=b.amount
                           AND l.occurred_on=b.paid_on AND l.type='PREMIUM_IN') AS matched_count
                  FROM contract c WHERE c.id=?
                """, plan.contract());
        assertThat(actual.get("status")).as("%s 계약 상태", plan.key()).isEqualTo(status);
        assertThat(number(actual, "monthly_premium")).isEqualTo(plan.monthly());
        for (String field : List.of("bill_count", "paid_count", "ledger_count", "matched_count")) {
            assertThat(number(actual, field)).as("%s %s", plan.key(), field).isEqualTo(installments);
        }
        assertThat(number(actual, "paid_total")).isEqualTo(plan.monthly() * installments);
        assertThat(number(actual, "ledger_total")).isEqualTo(plan.monthly() * installments);
        return actual;
    }

    private Map<String, Object> databaseSnapshot() {
        return jdbc.queryForMap("""
                SELECT (SELECT business_date FROM system_clock WHERE id=1) AS business_date,
                       (SELECT count(*) FROM contract) AS contracts,
                       (SELECT count(*) FROM premium_bill) AS bills,
                       (SELECT count(*) FROM ledger) AS ledger,
                       (SELECT count(*) FROM daily_work_run) AS daily_runs
                """);
    }
    private static long number(Map<String, Object> row, String field) { return ((Number) row.get(field)).longValue(); }
    private JsonNode call(MockHttpServletRequestBuilder request, String token, int expected) throws Exception {
        request.contentType(MediaType.APPLICATION_JSON);
        if (token != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    private String body(Object value) throws Exception { return json.writeValueAsString(value); }
    private record Plan(String key, long contract, long monthly) { }
}
