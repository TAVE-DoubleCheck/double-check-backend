package kr.tave.minicore.clock.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.contract.ContractFixtures;
import kr.tave.minicore.ledger.LedgerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "ingest.run-on-startup=false")
@AutoConfigureMockMvc
@Testcontainers
class ClockAdvanceApiIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired ClockService clock;
    @Autowired JwtProvider jwt;
    @Autowired LedgerService ledger;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void adminAdvancesRealPaymentFlowAndRepeatedRequestDoesNotAdvanceAgain() throws Exception {
        LocalDate from = clock.today();
        ContractFixtures fx = new ContractFixtures(jdbc);
        long contract = fx.active(fx.customer(), from, 10, true);
        long firstBill = jdbc.queryForObject(
                "SELECT id FROM premium_bill WHERE contract_id = ? AND installment_no = 1", Long.class, contract);
        new TransactionTemplate(transactions).executeWithoutResult(s -> ledger.recordPremiumIncome(firstBill));
        String body = mapper.writeValueAsString(Map.of("from", from, "months", 1));
        LocalDate target = from.plusMonths(1);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/api/admin/clock/advance").header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(jsonPath("$.from").value(from.toString()))
                    .andExpect(jsonPath("$.to").value(target.toString()));
        }
        assertThat(clock.today()).isEqualTo(target);
        assertThat(fx.ledgerCount(contract)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM premium_bill WHERE contract_id = ? AND installment_no = 2",
                String.class, contract)).isEqualTo("PAID");
    }

    @Test
    void mismatchReturnsPersistedRunIdAndRetryKeepsOriginalTarget() throws Exception {
        LocalDate from = clock.today();
        ContractFixtures fx = new ContractFixtures(jdbc);
        long contract = fx.active(fx.customer(), from.plusDays(2), 10, false);
        long bill = jdbc.queryForObject("SELECT id FROM premium_bill WHERE contract_id = ?", Long.class, contract);
        String body = mapper.writeValueAsString(Map.of("from", from, "days", 3));
        var response = mvc.perform(post("/api/admin/clock/advance")
                        .header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECONCILIATION_FAILED"))
                .andExpect(jsonPath("$.details.stoppedAt").value(from.plusDays(1).toString()))
                .andExpect(jsonPath("$.details.failedDate").value(from.plusDays(2).toString()))
                .andExpect(jsonPath("$.details.runId").isNumber()).andReturn();
        long runId = mapper.readTree(response.getResponse().getContentAsString()).path("details").path("runId").asLong();
        assertThat(clock.today()).isEqualTo(from.plusDays(1));
        assertThat(jdbc.queryForObject("SELECT status FROM reconciliation_run WHERE id = ?", String.class, runId))
                .isEqualTo("MISMATCH");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_issue WHERE run_id = ?", Integer.class, runId))
                .isPositive();
        new TransactionTemplate(transactions).executeWithoutResult(s -> ledger.recordPremiumIncome(bill));
        mvc.perform(post("/api/admin/clock/advance").header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.to").value(from.plusDays(3).toString()));
        assertThat(clock.today()).isEqualTo(from.plusDays(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"from\":\"2026-01-01\"}",
            "{\"days\":1}", "{\"from\":null,\"days\":1}",
            "{\"from\":\"2026-01-01\",\"days\":1,\"months\":1}",
            "{\"from\":\"2026-01-01\",\"days\":0}",
            "{\"from\":\"2026-01-01\",\"days\":-1}",
            "{\"from\":\"2026-01-01\",\"days\":367}",
            "{\"from\":\"2026-01-01\",\"months\":0}",
            "{\"from\":\"2026-01-01\",\"months\":13}",
            "{\"from\":\"2026-01-01\",\"days\":1.5}",
            "{\"from\":\"2026-01-01\",\"days\":\"1\"}",
            "{\"from\":\"2026-01-01\",\"days\":2147483648}",
            "{\"from\":\"invalid\",\"days\":1}", "null", "{"})
    void invalidInputDoesNotChangeDate(String body) throws Exception {
        LocalDate before = clock.today();
        mvc.perform(post("/api/admin/clock/advance").header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(clock.today()).isEqualTo(before);
    }

    @Test
    void anonymousAndCustomerCannotAdvanceDate() throws Exception {
        LocalDate before = clock.today();
        String body = mapper.writeValueAsString(Map.of("from", before, "days", 1));
        mvc.perform(post("/api/admin/clock/advance").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/clock/advance").header(HttpHeaders.AUTHORIZATION, bearer(Role.CUSTOMER))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        assertThat(clock.today()).isEqualTo(before);
    }

    @Test
    void futureBaseAndAlreadyPassedTargetAreRejected() throws Exception {
        LocalDate before = clock.today();
        for (LocalDate base : new LocalDate[]{before.plusDays(1), before.minusDays(2)}) {
            mvc.perform(post("/api/admin/clock/advance").header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of("from", base, "days", 1))))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLOCK_ADVANCE_CONFLICT"));
        }
        assertThat(clock.today()).isEqualTo(before);
    }

    @Test
    void concurrentIdenticalRequestsProcessOneDayOnly() throws Exception {
        LocalDate from = clock.today();
        String body = mapper.writeValueAsString(Map.of("from", from, "days", 1));
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var attempt = (java.util.concurrent.Callable<Integer>) () -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out");
                return mvc.perform(post("/api/admin/clock/advance").header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(clock.today()).isEqualTo(from.plusDays(1));
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM reconciliation_run
                    WHERE through_date = ? AND trigger_type = 'DAILY' AND status = 'BALANCED'
                    """, Integer.class, from.plusDays(1))).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private String bearer(Role role) {
        return "Bearer " + jwt.issue(new LoginUser(1L, "clock@test.local", role));
    }
}
