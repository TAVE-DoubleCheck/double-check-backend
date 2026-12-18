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

/** 실제 로그인·업무 API를 연결한다. 날짜 이동은 독립 커밋하므로 테스트 외부 트랜잭션을 사용하지 않는다. */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key",
        "auth.admin.email=flow-admin@test.local",
        "auth.admin.password=flow-admin-password-1234"
})
@AutoConfigureMockMvc
@Testcontainers
class InsuranceFlowIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void signupPaymentAutoDebitAndClockAdvanceEndInBalancedLedgerWithoutDuplicates() throws Exception {
        // 전용 컨테이너에 상품만 복원한다. 회원·계약·청구서·ledger를 SQL로 미리 만들지 않는다.
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/product_seed.sql")), "/tmp/products.sql");
        var restored = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-f", "/tmp/products.sql");
        assertThat(restored.getExitCode()).as("상품 시드 복원: %s", restored.getStderr()).isZero();

        String staff = login("flow-admin@test.local", "flow-admin-password-1234", "ADMIN");
        LocalDate initial = LocalDate.parse(call(get("/api/admin/clock"), staff, 200).path("businessDate").asText());
        // 준비 단계에서만 비어 있는 테스트 DB의 날짜를 앞으로 설정한다. DB 보호 트리거는 유지한다.
        LocalDate base = LocalDate.of(Math.max(initial.getYear(), 2026) + 1, 1, 31);
        jdbc.update("UPDATE system_clock SET business_date = ? WHERE id = 1", base);
        assertThat(call(get("/api/admin/clock"), staff, 200).path("businessDate").asText()).isEqualTo(base.toString());
        LocalDate birth = base.minusYears(30);
        LocalDate target = base.plusMonths(1);
        String email = "flow-customer@test.local";
        String password = "flow-customer-password-1234";

        JsonNode signup = call(post("/api/auth/signup").content(body(Map.of(
                "email", email, "password", password, "name", "흐름고객", "birthDate", birth, "sex", "M"))), null, 201);
        long customerId = signup.path("id").asLong();
        assertThat(customerId).isPositive();
        String customer = login(email, password, "CUSTOMER");
        assertThat(call(get("/api/me"), customer, 200).path("id").asLong()).isEqualTo(customerId);

        JsonNode quote = call(get("/api/products/4008400/quote").param("birthDate", birth.toString())
                .param("sex", "M").param("amount", "10000000").param("payTermYears", "10")
                .param("insureTermCode", "99"), null, 200);
        long premium = quote.path("monthlyPremium").asLong();
        assertThat(premium).isPositive();
        assertThat(quote.path("insuranceAge").asInt()).isEqualTo(30);

        JsonNode applied = call(post("/api/contracts").content(body(Map.of(
                "productCode", "4008400", "insureTermCode", "99", "amount", 10_000_000,
                "payTermYears", 10, "beneficiaryName", "수익자", "beneficiaryRelation", "SPOUSE",
                "expectedVersionId", quote.path("versionId").asLong(), "expectedMonthlyPremium", premium))), customer, 201);
        long contract = applied.path("contractId").asLong();
        long firstBill = applied.path("firstBill").path("billId").asLong();
        assertThat(applied.path("status").asText()).isEqualTo("PENDING");
        assertThat(applied.path("versionId").asLong()).isEqualTo(quote.path("versionId").asLong());
        assertThat(applied.path("monthlyPremium").asLong()).isEqualTo(premium);
        assertThat(applied.path("firstBill").path("amount").asLong()).isEqualTo(premium);
        assertThat(applied.path("firstBill").path("dueDate").asText()).isEqualTo(base.toString());
        assertThat(call(get("/api/contracts/{id}/bills", contract), customer, 200).size()).isEqualTo(1);

        JsonNode paid = call(post("/api/bills/{id}/pay", firstBill), customer, 200);
        assertThat(paid.path("contractStatus").asText()).isEqualTo("ACTIVE");
        assertThat(paid.path("bill").path("paidOn").asText()).isEqualTo(base.toString());
        assertThat(paid.path("bill").path("paidChannel").asText()).isEqualTo("ONLINE");
        assertThat(paid.path("ledgerEntryId").asLong()).isPositive();
        Map<String, Object> firstSnapshot = records(contract);
        assertThat(firstSnapshot.get("ledger_count")).isEqualTo(1L);
        assertThat(call(post("/api/bills/{id}/pay", firstBill), customer, 409).path("code").asText())
                .isEqualTo("BILL_ALREADY_PAID");
        assertThat(records(contract)).isEqualTo(firstSnapshot);

        JsonNode setting = call(patch("/api/contracts/{id}/auto-debit", contract)
                .content(body(Map.of("enabled", true))), customer, 200);
        assertThat(setting.path("autoDebit").asBoolean()).isTrue();
        String advanceBody = body(Map.of("from", base, "months", 1));
        call(post("/api/admin/clock/advance").content(advanceBody), null, 401);
        call(post("/api/admin/clock/advance").content(advanceBody), customer, 403);
        assertThat(call(get("/api/admin/clock"), staff, 200).path("businessDate").asText()).isEqualTo(base.toString());

        JsonNode advanced = call(post("/api/admin/clock/advance").content(advanceBody), staff, 200);
        assertThat(advanced.path("to").asText()).isEqualTo(target.toString());
        assertThat(advanced.path("counts").path("billsIssued").asLong()).isEqualTo(1);
        assertThat(advanced.path("counts").path("autoDebited").asLong()).isEqualTo(1);
        JsonNode detail = call(get("/api/contracts/{id}", contract), customer, 200);
        assertThat(detail.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(detail.path("contractDate").asText()).isEqualTo(base.toString());
        assertThat(detail.path("billingDay").asInt()).isEqualTo(31);
        assertThat(detail.path("paidInstallments").asInt()).isEqualTo(2);
        JsonNode bills = call(get("/api/contracts/{id}/bills", contract), customer, 200);
        assertThat(bills.size()).isEqualTo(2);
        for (var bill : bills) {
            assertThat(bill.path("status").asText()).isEqualTo("PAID");
            assertThat(bill.path("amount").asLong()).isEqualTo(premium);
        }
        assertThat(bills.get(1).path("installmentNo").asInt()).isEqualTo(2);
        assertThat(bills.get(1).path("dueDate").asText()).isEqualTo(target.toString());
        assertThat(bills.get(1).path("paidOn").asText()).isEqualTo(target.toString());
        assertThat(bills.get(1).path("paidChannel").asText()).isEqualTo("AUTO_DEBIT");
        JsonNode history = call(get("/api/contracts/{id}/history", contract), customer, 200);
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).path("toStatus").asText()).isEqualTo("PENDING");
        assertThat(history.get(1).path("toStatus").asText()).isEqualTo("ACTIVE");

        JsonNode runs = call(get("/api/admin/batch/runs").param("from", target.toString()).param("to", target.toString()), staff, 200);
        assertThat(runs.path("total").asLong()).isEqualTo(1);
        JsonNode run = runs.path("items").get(0);
        assertThat(run.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(run.path("steps").size()).isEqualTo(5);
        for (var step : run.path("steps")) assertThat(step.path("status").asText()).isEqualTo("SUCCEEDED");
        JsonNode items = call(get("/api/admin/batch/runs/{date}/items", target), staff, 200);
        assertThat(items.path("total").asLong()).isEqualTo(2);
        for (var item : items.path("items")) {
            assertThat(item.path("contractId").asLong()).isEqualTo(contract);
            assertThat(item.path("customerId").asLong()).isEqualTo(customerId);
            assertThat(item.path("outcome").asText()).isEqualTo("COMMITTED");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE status='SUCCEEDED'", Long.class))
                .isEqualTo(ChronoUnit.DAYS.between(base, target));

        Map<String, Object> afterAdvance = records(contract);
        assertThat(afterAdvance).containsEntry("bill_count", 2L).containsEntry("ledger_count", 2L)
                .containsEntry("paid_total", premium * 2).containsEntry("ledger_total", premium * 2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM premium_bill b JOIN ledger l ON l.premium_bill_id = b.id
                 WHERE b.contract_id=? AND l.contract_id=b.contract_id AND l.type='PREMIUM_IN'
                   AND l.amount=b.amount AND l.occurred_on=b.paid_on
                """, Long.class, contract)).isEqualTo(2);
        // 합계뿐 아니라 같은 요청이 새로운 업무·검사 이력을 만들지 않는지도 확인한다.
        assertThat(call(post("/api/admin/clock/advance").content(advanceBody), staff, 200)).isEqualTo(advanced);
        assertThat(records(contract)).isEqualTo(afterAdvance);

        call(post("/api/admin/reconciliation/run"), customer, 403);
        JsonNode reconciled = call(post("/api/admin/reconciliation/run"), staff, 200);
        assertThat(reconciled.path("status").asText()).isEqualTo("BALANCED");
        assertThat(reconciled.path("mismatchCount").asInt()).isZero();
        assertThat(reconciled.path("premiumInTotal").asLong()).isEqualTo(premium * 2);
        assertThat(reconciled.path("claimOutTotal").asLong()).isZero();
        assertThat(reconciled.path("throughDate").asText()).isEqualTo(target.toString());
        assertThat(reconciled.path("checks").isEmpty()).isFalse();
        for (var check : reconciled.path("checks")) assertThat(check.path("passed").asBoolean()).isTrue();
        assertThat(call(get("/api/admin/reconciliation/runs/{id}/mismatches", reconciled.path("runId").asLong()), staff, 200)
                .path("total").asLong()).isZero();
        JsonNode matched = call(get("/api/admin/reconciliation/contracts"), staff, 200).path("items").get(0);
        assertThat(matched.path("contractId").asLong()).isEqualTo(contract);
        assertThat(matched.path("paidBillTotal").asLong()).isEqualTo(premium * 2);
        assertThat(matched.path("ledgerIncomeTotal").asLong()).isEqualTo(premium * 2);
        assertThat(matched.path("difference").asLong()).isZero();
        assertThat(matched.path("matched").asBoolean()).isTrue();
        assertThat(records(contract)).containsEntry("bill_count", 2L).containsEntry("ledger_count", 2L)
                .containsEntry("ledger_total", premium * 2);
    }

    private String login(String email, String password, String role) throws Exception {
        var login = call(post("/api/auth/login").content(body(Map.of("email", email, "password", password))), null, 200);
        assertThat(login.path("user").path("role").asText()).isEqualTo(role);
        assertThat(login.path("accessToken").asText()).isNotBlank();
        return login.path("accessToken").asText();
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token, int expected) throws Exception {
        request.contentType(MediaType.APPLICATION_JSON);
        if (token != null) request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        var result = mvc.perform(request).andExpect(status().is(expected)).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String body(Object value) throws Exception { return json.writeValueAsString(value); }

    private Map<String, Object> records(long contract) {
        return jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM premium_bill WHERE contract_id=?) AS bill_count,
                       (SELECT count(*) FROM ledger WHERE contract_id=?) AS ledger_count,
                       (SELECT coalesce(sum(amount),0)::bigint FROM premium_bill WHERE contract_id=? AND status='PAID') AS paid_total,
                       (SELECT coalesce(sum(amount),0)::bigint FROM ledger WHERE contract_id=? AND type='PREMIUM_IN') AS ledger_total,
                       (SELECT count(*) FROM contract_history WHERE contract_id=?) AS history_count,
                       (SELECT count(*) FROM daily_work_run) AS daily_count,
                       (SELECT count(*) FROM daily_work_item) AS item_count,
                       (SELECT count(*) FROM reconciliation_run) AS reconciliation_count
                """, contract, contract, contract, contract, contract);
    }
}
