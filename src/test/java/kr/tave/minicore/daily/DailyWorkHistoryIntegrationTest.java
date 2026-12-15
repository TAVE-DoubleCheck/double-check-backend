package kr.tave.minicore.daily;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "ingest.run-on-startup=false")
@AutoConfigureMockMvc
@Testcontainers
class DailyWorkHistoryIntegrationTest {
    @Container @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired JdbcTemplate jdbc;
    @Autowired ClockService clock;
    @Autowired LedgerService ledger;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtProvider jwt;

    @Test
    void successStoresStepsItemsAndStableAdvanceCounts() throws Exception {
        LocalDate from = clock.today();
        long contract = active(from.minusMonths(1), true);
        LocalDate date = from.plusDays(1);
        String body = mapper.writeValueAsString(Map.of("from", from, "days", 1));
        JsonNode first = body(mvc.perform(admin(post("/api/admin/clock/advance"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn());
        JsonNode repeated = body(mvc.perform(admin(post("/api/admin/clock/advance"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn());
        assertThat(repeated).isEqualTo(first);
        assertThat(first.path("counts").path("billsIssued").asLong()).isPositive();
        assertThat(first.path("counts").path("autoDebited").asLong()).isPositive();
        long run = latest(date);
        JsonNode list = body(mvc.perform(admin(get("/api/admin/batch/runs")).param("from", date.toString())
                .param("to", date.toString()).param("size", "1")).andExpect(status().isOk()).andReturn());
        assertThat(list.path("total").asLong()).isEqualTo(1);
        assertThat(list.path("items").get(0).path("steps").size()).isEqualTo(5);
        assertThat(list.path("items").get(0).path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(list.path("items").get(0).path("reconciliationRunId").asLong()).isPositive();
        mvc.perform(admin(get("/api/admin/batch/runs/" + date + "/items")).param("step", "AUTO_DEBIT").param("runId", "" + run))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].outcome").value("COMMITTED"));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM daily_work_item WHERE run_id = ? AND contract_id = ?
                  AND operation IN ('BILL_ISSUE','AUTO_DEBIT')
                """, Integer.class, run, contract)).isEqualTo(2);
    }

    @Test
    void failedAttemptPreservesRolledBackSourceIdsAndConcurrentRetryIsIdempotent() throws Exception {
        LocalDate from = clock.today();
        LocalDate date = from.plusDays(1);
        long contract = active(from.minusMonths(1), true);
        jdbc.update("UPDATE contract SET insure_term_code = '10' WHERE id = ?", contract);
        long failed;
        try {
            JsonNode error = body(mvc.perform(admin(post("/api/admin/clock/advance"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(Map.of("from", from, "days", 1))))
                    .andExpect(status().isInternalServerError()).andReturn());
            failed = error.path("details").path("batchRunId").asLong();
            assertThat(failed).isPositive();
            assertThat(clock.today()).isEqualTo(from);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM premium_bill WHERE contract_id = ?", Integer.class, contract)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT status FROM daily_work_run WHERE id = ?", String.class, failed)).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("SELECT failed_stage FROM daily_work_run WHERE id = ?", String.class, failed)).isEqualTo("MATURITY");
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM daily_work_item i LEFT JOIN premium_bill b ON b.id = i.bill_id
                    WHERE i.run_id = ? AND i.contract_id = ? AND i.operation = 'BILL_ISSUE' AND b.id IS NULL
                    """, Integer.class, failed, contract)).isEqualTo(1);
            mvc.perform(admin(get("/api/admin/batch/runs/" + date + "/items")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].outcome").value("ROLLED_BACK"));
            mvc.perform(admin(get("/api/admin/batch/runs")).param("from", date.toString()).param("to", date.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].counts.autoDebited").value(0))
                    .andExpect(jsonPath("$.items[0].steps[0].status").value("ROLLED_BACK"))
                    .andExpect(jsonPath("$.items[0].steps[3].status").value("FAILED"))
                    .andExpect(jsonPath("$.items[0].steps[4].status").value("SKIPPED"));
        } finally {
            jdbc.update("UPDATE contract SET insure_term_code = '99' WHERE id = ?", contract);
        }
        var pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            java.util.concurrent.Callable<JsonNode> retry = () -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out");
                return body(mvc.perform(admin(post("/api/admin/batch/runs/" + date + "/retry")))
                        .andExpect(status().isOk()).andReturn());
            };
            var first = pool.submit(retry);
            var second = pool.submit(retry);
            start.countDown();
            JsonNode success = first.get(30, TimeUnit.SECONDS);
            assertThat(second.get(30, TimeUnit.SECONDS).path("runId").asLong()).isEqualTo(success.path("runId").asLong());
            assertThat(success.path("status").asText()).isEqualTo("SUCCEEDED");
            assertThat(success.path("runId").asLong()).isNotEqualTo(failed);
            assertThat(clock.today()).isEqualTo(date);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE business_date = ?", Integer.class, date)).isEqualTo(2);
            mvc.perform(admin(get("/api/admin/batch/runs/" + date + "/items")).param("runId", "" + failed))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].outcome").value("ROLLED_BACK"));
        } finally {
            start.countDown(); pool.shutdownNow(); pool.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void reconciliationFailureLinksBothHistoriesAndDefaultRangeIncludesNextFailedDay() throws Exception {
        LocalDate from = clock.today();
        LocalDate date = from.plusDays(1);
        ContractFixtures fx = new ContractFixtures(jdbc);
        long contract = fx.active(fx.customer(), date, 10, false); // 장부가 없는 미래 첫 납부
        long bill = jdbc.queryForObject("SELECT id FROM premium_bill WHERE contract_id = ?", Long.class, contract);
        try {
            JsonNode error = body(mvc.perform(admin(post("/api/admin/clock/advance"))
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("from", from, "days", 1))))
                    .andExpect(status().isConflict()).andReturn());
            long batch = error.path("details").path("batchRunId").asLong();
            long reconciliation = error.path("details").path("runId").asLong();
            assertThat(batch).isPositive(); assertThat(reconciliation).isPositive();
            assertThat(jdbc.queryForObject("SELECT reconciliation_run_id FROM daily_work_run WHERE id = ?", Long.class, batch))
                    .isEqualTo(reconciliation);
            mvc.perform(admin(get("/api/admin/batch/runs"))).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].runId").value(batch));
            mvc.perform(admin(post("/api/admin/batch/runs/" + date + "/retry")))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.details.batchRunId").isNumber());
        } finally {
            new TransactionTemplate(transactions).executeWithoutResult(s -> ledger.recordPremiumIncome(bill));
        }
        mvc.perform(admin(post("/api/admin/batch/runs/" + date + "/retry")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void successAuditWriteFailureIsRecordedAfterRollbackWithoutDeadlock() throws Exception {
        LocalDate from = clock.today();
        jdbc.execute("""
                CREATE FUNCTION test_reject_success_step() RETURNS trigger AS $$
                BEGIN
                    IF EXISTS (SELECT 1 FROM daily_work_run WHERE id = NEW.run_id AND status = 'SUCCEEDED') THEN
                        RAISE EXCEPTION 'injected success audit failure';
                    END IF;
                    RETURN NEW;
                END; $$ LANGUAGE plpgsql
                """);
        jdbc.execute("CREATE TRIGGER test_reject_success_step BEFORE INSERT ON daily_work_step FOR EACH ROW EXECUTE FUNCTION test_reject_success_step()");
        try {
            JsonNode error = body(mvc.perform(admin(post("/api/admin/clock/advance"))
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("from", from, "days", 1))))
                    .andExpect(status().isInternalServerError()).andReturn());
            long run = error.path("details").path("batchRunId").asLong();
            assertThat(run).isPositive();
            assertThat(clock.today()).isEqualTo(from);
            assertThat(jdbc.queryForObject("SELECT failed_stage FROM daily_work_run WHERE id = ?", String.class, run)).isEqualTo("COMMIT");
            assertThat(jdbc.queryForObject("SELECT reconciliation_run_id FROM daily_work_run WHERE id = ?", Long.class, run)).isNull();
        } finally {
            jdbc.execute("DROP TRIGGER test_reject_success_step ON daily_work_step");
            jdbc.execute("DROP FUNCTION test_reject_success_step()");
        }
        mvc.perform(admin(post("/api/admin/batch/runs/" + from.plusDays(1) + "/retry")))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"?page=-1", "?size=0", "?size=101", "?from=2027-02-02&to=2027-02-01", "?from=bad"})
    void invalidRangeAndPaginationAreRejected(String query) throws Exception {
        mvc.perform(admin(get("/api/admin/batch/runs" + query))).andExpect(status().isBadRequest());
    }

    @Test
    void missingDateWrongRunAndUnknownStepAreRejected() throws Exception {
        LocalDate date = clock.today().plusYears(10);
        mvc.perform(admin(get("/api/admin/batch/runs/" + date + "/items"))).andExpect(status().isNotFound());
        mvc.perform(admin(post("/api/admin/batch/runs/" + date + "/retry"))).andExpect(status().isNotFound());
        mvc.perform(admin(get("/api/admin/batch/runs/" + date + "/items")).param("step", "WRONG"))
                .andExpect(status().isBadRequest());
        mvc.perform(admin(get("/api/admin/batch/runs/" + date + "/items")).param("runId", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(admin(get("/api/admin/batch/runs")).param("from", date.toString()).param("to", date.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void retryCannotSkipDaysEvenWhenFutureFailureExists() throws Exception {
        LocalDate from = clock.today();
        LocalDate future = from.plusDays(2);
        long fakeRun = jdbc.queryForObject("""
                INSERT INTO daily_work_run(business_date, status, failed_stage, error_code, started_at)
                VALUES (?, 'FAILED', 'START', 'DAILY_WORK_FAILED', clock_timestamp()) RETURNING id
                """, Long.class, future);
        try {
            mvc.perform(admin(post("/api/admin/batch/runs/" + future + "/retry")))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BATCH_RETRY_NOT_ALLOWED"));
            assertThat(clock.today()).isEqualTo(from);
        } finally {
            // 실제 처리 이력이 아닌 테스트용 가상 행만 제거한다.
            jdbc.update("DELETE FROM daily_work_run WHERE id = ?", fakeRun);
        }
    }

    @Test
    void overdueLapseAndVoidHaveSeparateItemsAndCounts() throws Exception {
        LocalDate from = clock.today();
        ContractFixtures fx = new ContractFixtures(jdbc);
        long lapsed = active(from.minusMonths(4), false);
        fx.bill(lapsed, 2, from.minusMonths(3), from);
        long voided = fx.pending(fx.customer(), from.minusDays(31));
        LocalDate date = from.plusDays(1);
        JsonNode result = body(mvc.perform(admin(post("/api/admin/clock/advance"))
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("from", from, "days", 1))))
                .andExpect(status().isOk()).andReturn());
        assertThat(result.path("counts").path("overdue").asLong()).isPositive();
        assertThat(result.path("counts").path("lapsed").asLong()).isPositive();
        assertThat(result.path("counts").path("voided").asLong()).isPositive();
        assertThat(result.path("counts").path("matured").asLong()).isZero();
        assertThat(fx.status(lapsed)).isEqualTo("LAPSED");
        assertThat(fx.status(voided)).isEqualTo("VOID");
        long run = latest(date);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_item WHERE run_id = ? AND contract_id = ? AND operation = 'LAPSE'",
                Integer.class, run, lapsed)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_item WHERE run_id = ? AND contract_id = ? AND operation = 'VOID'",
                Integer.class, run, voided)).isEqualTo(1);
        mvc.perform(admin(get("/api/admin/batch/runs/" + date.plusDays(1) + "/items")).param("runId", "" + run))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyAdminsCanReadAndRetry() throws Exception {
        LocalDate date = clock.today();
        for (var request : new MockHttpServletRequestBuilder[]{get("/api/admin/batch/runs"),
                get("/api/admin/batch/runs/" + date + "/items"), post("/api/admin/batch/runs/" + date + "/retry")}) {
            mvc.perform(request).andExpect(status().isUnauthorized());
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(Role.CUSTOMER)))
                    .andExpect(status().isForbidden());
        }
        assertThat(clock.today()).isEqualTo(date);
    }

    private long active(LocalDate date, boolean autoDebit) {
        ContractFixtures fx = new ContractFixtures(jdbc);
        long contract = fx.active(fx.customer(), date, 10, autoDebit);
        long bill = jdbc.queryForObject("SELECT id FROM premium_bill WHERE contract_id = ?", Long.class, contract);
        new TransactionTemplate(transactions).executeWithoutResult(s -> ledger.recordPremiumIncome(bill));
        return contract;
    }
    private long latest(LocalDate date) {
        return jdbc.queryForObject("SELECT max(id) FROM daily_work_run WHERE business_date = ?", Long.class, date);
    }
    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, bearer(Role.ADMIN));
    }
    private String bearer(Role role) { return "Bearer " + jwt.issue(new LoginUser(1L, "batch@test.local", role)); }
    private JsonNode body(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }
}
