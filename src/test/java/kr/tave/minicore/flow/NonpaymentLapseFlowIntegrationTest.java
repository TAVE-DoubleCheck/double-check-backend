package kr.tave.minicore.flow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 API로 가입·첫 납부 후 미납 경계와 실효를 검증한다. 외부 테스트 트랜잭션을 사용하지 않는다. */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false", "ingest.service-key=test-key",
        "auth.admin.email=lapse-admin@test.local", "auth.admin.password=lapse-admin-password-1234"
})
@AutoConfigureMockMvc
@Testcontainers
class NonpaymentLapseFlowIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void unpaidPremiumRemainsActiveThroughGraceEndThenLapsesWithoutInventedIncome() throws Exception {
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/product_seed.sql")), "/tmp/products.sql");
        var seed = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-f", "/tmp/products.sql");
        assertThat(seed.getExitCode()).as(seed.getStderr()).isZero();
        String staff = login("lapse-admin@test.local", "lapse-admin-password-1234", "ADMIN");
        LocalDate initial = LocalDate.parse(call(get("/api/admin/clock"), staff, 200).required("businessDate").asText());
        LocalDate base = LocalDate.of(Math.max(initial.getYear(), 2026) + 1, 2, 15);
        // 비어 있는 테스트 DB의 초기 날짜만 앞으로 설정한다. 이후 이동은 직원 API로만 한다.
        jdbc.update("UPDATE system_clock SET business_date=? WHERE id=1", base);
        LocalDate due = LocalDate.of(base.getYear(), 3, 15);
        LocalDate graceEnd = LocalDate.of(base.getYear(), 5, 31);
        LocalDate lapseDate = LocalDate.of(base.getYear(), 6, 1);
        LocalDate birth = base.minusYears(30);

        String email = "lapse-customer@test.local";
        String password = "lapse-customer-password-1234";
        JsonNode signup = call(post("/api/auth/signup").content(body(Map.of("email", email, "password", password,
                "name", "미납고객", "birthDate", birth, "sex", "M"))), null, 201);
        long customerId = signup.required("id").asLong();
        String customer = login(email, password, "CUSTOMER");
        JsonNode quote = call(get("/api/products/4008400/quote").param("birthDate", birth.toString()).param("sex", "M")
                .param("payTermYears", "10").param("amount", "10000000").param("insureTermCode", "99"), null, 200);
        long premium = quote.required("monthlyPremium").asLong();
        assertThat(premium).isPositive();
        JsonNode applied = call(post("/api/contracts").content(body(Map.of(
                "productCode", "4008400", "amount", 10_000_000, "insureTermCode", "99", "payTermYears", 10,
                "beneficiaryName", "수익자", "beneficiaryRelation", "SPOUSE",
                "expectedVersionId", quote.required("versionId").asLong(), "expectedMonthlyPremium", premium))), customer, 201);
        long contract = applied.required("contractId").asLong();
        long firstBill = applied.required("firstBill").required("billId").asLong();
        assertThat(applied.required("status").asText()).isEqualTo("PENDING");
        assertThat(call(post("/api/bills/{id}/pay", firstBill), customer, 200).required("contractStatus").asText()).isEqualTo("ACTIVE");
        for (boolean enabled : new boolean[]{true, false}) {
            assertThat(call(patch("/api/contracts/{id}/auto-debit", contract).content(body(Map.of("enabled", enabled))), customer, 200)
                    .required("autoDebit").asBoolean()).isEqualTo(enabled);
        }

        JsonNode dueRun = advance(base, due, staff);
        assertThat(dueRun.required("counts").required("autoDebited").asLong()).isZero();
        assertState(contract, customer, "ACTIVE");
        JsonNode bills = call(get("/api/contracts/{id}/bills", contract), customer, 200);
        assertThat(bills.size()).isEqualTo(2);
        JsonNode second = bills.get(1);
        long unpaidBill = second.required("billId").asLong();
        assertThat(second.required("installmentNo").asInt()).isEqualTo(2);
        assertThat(second.required("dueDate").asText()).isEqualTo(due.toString());
        assertThat(second.required("graceEndDate").asText()).isEqualTo(graceEnd.toString());
        assertThat(second.required("status").asText()).isEqualTo("ISSUED");
        assertThat(second.required("paidOn").isNull()).isTrue();
        assertOnlyFirstIncome(contract, firstBill, premium);
        assertBalanced(staff, premium, due);

        JsonNode overdue = advance(due, due.plusDays(1), staff);
        assertThat(overdue.required("counts").required("overdue").asLong()).isEqualTo(1);
        assertState(contract, customer, "ACTIVE");
        assertThat(call(get("/api/contracts/{id}/bills", contract), customer, 200).get(1).required("status").asText()).isEqualTo("OVERDUE");
        JsonNode overdueItems = call(get("/api/admin/batch/runs/{date}/items", due.plusDays(1)).param("step", "OVERDUE"), staff, 200);
        assertThat(overdueItems.required("total").asLong()).isEqualTo(1);
        assertThat(overdueItems.required("items").get(0).required("billId").asLong()).isEqualTo(unpaidBill);
        assertThat(overdueItems.required("items").get(0).required("fromStatus").asText()).isEqualTo("ISSUED");
        assertThat(overdueItems.required("items").get(0).required("toStatus").asText()).isEqualTo("OVERDUE");

        advance(due.plusDays(1), graceEnd, staff);
        assertState(contract, customer, "ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contract_history WHERE contract_id=? AND to_status='LAPSED'",
                Long.class, contract)).isZero();
        assertThat(call(get("/api/contracts/{id}/bills", contract), customer, 200).size()).isEqualTo(4);
        assertOnlyFirstIncome(contract, firstBill, premium);
        assertBalanced(staff, premium, graceEnd);

        JsonNode lapsed = advance(graceEnd, lapseDate, staff);
        assertThat(lapsed.required("counts").required("lapsed").asLong()).isEqualTo(1);
        assertState(contract, customer, "LAPSED");
        JsonNode history = call(get("/api/contracts/{id}/history", contract), customer, 200);
        assertThat(history.size()).isEqualTo(3);
        JsonNode event = history.get(2);
        assertThat(event.required("fromStatus").asText()).isEqualTo("ACTIVE");
        assertThat(event.required("toStatus").asText()).isEqualTo("LAPSED");
        assertThat(event.required("occurredOn").asText()).isEqualTo(lapseDate.toString());
        assertThat(event.required("actorType").asText()).isEqualTo("BATCH");
        JsonNode items = call(get("/api/admin/batch/runs/{date}/items", lapseDate).param("step", "LAPSE"), staff, 200);
        assertThat(items.required("total").asLong()).isEqualTo(1);
        JsonNode item = items.required("items").get(0);
        assertThat(item.required("contractId").asLong()).isEqualTo(contract);
        assertThat(item.required("customerId").asLong()).isEqualTo(customerId);
        assertThat(item.required("billId").asLong()).isEqualTo(unpaidBill);
        assertThat(item.required("outcome").asText()).isEqualTo("COMMITTED");
        JsonNode run = call(get("/api/admin/batch/runs").param("from", lapseDate.toString()).param("to", lapseDate.toString()), staff, 200);
        assertThat(run.required("total").asLong()).isEqualTo(1);
        assertThat(run.required("items").get(0).required("status").asText()).isEqualTo("SUCCEEDED");

        Map<String, Object> afterLapse = financialSnapshot(contract);
        assertThat(afterLapse).containsEntry("bill_count", 4L).containsEntry("paid_count", 1L)
                .containsEntry("ledger_count", 1L).containsEntry("lapse_count", 1L);
        long runCount = jdbc.queryForObject("SELECT count(*) FROM daily_work_run", Long.class);
        assertThat(advance(graceEnd, lapseDate, staff)).isEqualTo(lapsed);
        assertThat(financialSnapshot(contract)).isEqualTo(afterLapse);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run", Long.class)).isEqualTo(runCount);
        assertThat(call(post("/api/bills/{id}/pay", unpaidBill), customer, 409).required("code").asText()).isEqualTo("BILL_NOT_PAYABLE");
        assertThat(financialSnapshot(contract)).isEqualTo(afterLapse);
        assertBalanced(staff, premium, lapseDate);

        // 6월·7월 납입일을 모두 지나도 실효 계약에 새 청구서·입금·실효 이력이 생기지 않는다.
        LocalDate later = LocalDate.of(base.getYear(), 7, 16);
        advance(lapseDate, later, staff);
        assertState(contract, customer, "LAPSED");
        assertThat(financialSnapshot(contract)).isEqualTo(afterLapse);
        assertOnlyFirstIncome(contract, firstBill, premium);
        assertBalanced(staff, premium, later);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE status='FAILED'", Long.class)).isZero();
    }

    private JsonNode advance(LocalDate from, LocalDate to, String staff) throws Exception {
        var result = call(post("/api/admin/clock/advance").content(body(Map.of(
                "from", from, "days", ChronoUnit.DAYS.between(from, to)))), staff, 200);
        assertThat(result.required("to").asText()).isEqualTo(to.toString());
        assertThat(call(get("/api/admin/clock"), staff, 200).required("businessDate").asText()).isEqualTo(to.toString());
        return result;
    }
    private void assertState(long contract, String customer, String state) throws Exception {
        var detail = call(get("/api/contracts/{id}", contract), customer, 200);
        assertThat(detail.required("status").asText()).isEqualTo(state);
        assertThat(detail.required("autoDebit").asBoolean()).isFalse();
    }
    private void assertOnlyFirstIncome(long contract, long firstBill, long premium) {
        Map<String, Object> actual = financialSnapshot(contract);
        assertThat(actual).containsEntry("ledger_count", 1L).containsEntry("paid_count", 1L)
                .containsEntry("ledger_total", premium).containsEntry("paid_total", premium);
        assertThat(jdbc.queryForObject("SELECT premium_bill_id FROM ledger WHERE contract_id=?", Long.class, contract)).isEqualTo(firstBill);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM premium_bill b JOIN ledger l ON l.premium_bill_id=b.id WHERE b.contract_id=? AND b.status<>'PAID'",
                Long.class, contract)).isZero();
    }
    private void assertBalanced(String staff, long premium, LocalDate date) throws Exception {
        var result = call(post("/api/admin/reconciliation/run"), staff, 200);
        assertThat(result.required("throughDate").asText()).isEqualTo(date.toString());
        assertThat(result.required("status").asText()).isEqualTo("BALANCED");
        assertThat(result.required("mismatchCount").asInt()).isZero();
        assertThat(result.required("premiumInTotal").asLong()).isEqualTo(premium);
        assertThat(result.required("claimOutTotal").asLong()).isZero();
        assertThat(result.required("checks").size()).isPositive();
        for (var check : result.required("checks")) assertThat(check.required("passed").asBoolean()).isTrue();
        assertThat(call(get("/api/admin/reconciliation/runs/{id}/mismatches", result.required("runId").asLong()), staff, 200)
                .required("total").asLong()).isZero();
    }
    private Map<String, Object> financialSnapshot(long contract) {
        return jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM premium_bill WHERE contract_id=?) AS bill_count,
                       (SELECT count(*) FROM premium_bill WHERE contract_id=? AND status='PAID') AS paid_count,
                       (SELECT coalesce(sum(amount),0)::bigint FROM premium_bill WHERE contract_id=? AND status='PAID') AS paid_total,
                       (SELECT count(*) FROM ledger WHERE contract_id=?) AS ledger_count,
                       (SELECT coalesce(sum(amount),0)::bigint FROM ledger WHERE contract_id=?) AS ledger_total,
                       (SELECT count(*) FROM contract_history WHERE contract_id=? AND to_status='LAPSED') AS lapse_count
                """, contract, contract, contract, contract, contract, contract);
    }
    private String login(String email, String password, String role) throws Exception {
        var result = call(post("/api/auth/login").content(body(Map.of("email", email, "password", password))), null, 200);
        assertThat(result.required("user").required("role").asText()).isEqualTo(role);
        assertThat(result.required("accessToken").asText()).isNotBlank();
        return result.required("accessToken").asText();
    }
    private JsonNode call(MockHttpServletRequestBuilder request, String token, int expected) throws Exception {
        request.contentType(MediaType.APPLICATION_JSON);
        if (token != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    private String body(Object value) throws Exception { return json.writeValueAsString(value); }
}
