package kr.tave.minicore.ledger.api;

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.ledger.LedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// MockMvc는 테스트 스레드에서 실행되므로 각 테스트의 데이터와 검사 기록은 테스트 트랜잭션과 함께 롤백된다.
@SpringBootTest(properties = "ingest.run-on-startup=false")
@AutoConfigureMockMvc
@Testcontainers
@Transactional
class ReconciliationApiIntegrationTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final long STAFF_ID = 7L;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtProvider jwtProvider;
    @Autowired ClockService clock;
    @Autowired LedgerService ledger;

    private LocalDate today;
    private long contractId;
    private long billId;

    @BeforeEach
    void prepare() {
        today = clock.today();
        String code = "A" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        jdbc.update("INSERT INTO product(product_code, short_name, terms_code) VALUES (?, ?, ?)", code, code, code);
        long version = jdbc.queryForObject("""
                INSERT INTO product_version(product_code, effective_from)
                VALUES (?, DATE '2020-01-01') RETURNING id
                """, Long.class, code);
        long userId = jdbc.queryForObject("""
                INSERT INTO users(email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', 'api-test', DATE '1996-01-01', 'M', 'CUSTOMER') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local");
        contractId = jdbc.queryForObject("""
                INSERT INTO contract(user_id, version_id, sex, insurance_age, insured_amount, monthly_premium,
                    pay_term_plan_type, pay_term_plan_value, pay_term_years, insure_term_code,
                    applied_on, contract_date, billing_day, status, beneficiary_name, beneficiary_relation)
                VALUES (?, ?, 'M', 30, 50000000, 50000, 'FIXED_YEARS', 10, 10, '99',
                    ?, ?, 1, 'ACTIVE', 'beneficiary', 'SPOUSE') RETURNING id
                """, Long.class, userId, version, today.minusMonths(1), today.minusMonths(1));
        billId = jdbc.queryForObject("""
                INSERT INTO premium_bill(contract_id, installment_no, due_date, grace_end_date, amount,
                    status, paid_on, paid_channel)
                VALUES (?, 1, ?, ?, 50000, 'PAID', ?, 'ONLINE') RETURNING id
                """, Long.class, contractId, today, today.plusMonths(2), today);
    }

    @Test
    void manualRunRecordsMismatchAndEveryQueryShowsIt() throws Exception {
        // ledger 없이 납부 완료된 청구서 → MISSING_ENTRY
        String body = mvc.perform(post("/api/admin/reconciliation/run").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.throughDate").value(today.toString()))
                .andExpect(jsonPath("$.trigger").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("MISMATCH"))
                .andExpect(jsonPath("$.checks.length()").value(7))
                .andExpect(jsonPath("$.checks[?(@.type == 'MISSING_ENTRY')].passed").value(hasItem(false)))
                .andExpect(jsonPath("$.checks[?(@.type == 'AMOUNT_MISMATCH')].passed").value(hasItem(true)))
                .andReturn().getResponse().getContentAsString();
        long runId = Long.parseLong(body.replaceAll(".*\"runId\":(\\d+).*", "$1"));
        assertThat(jdbc.queryForObject("SELECT executed_by FROM reconciliation_run WHERE id = ?", Long.class, runId))
                .isEqualTo(STAFF_ID);

        mvc.perform(get("/api/admin/reconciliation").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(runId))
                .andExpect(jsonPath("$.status").value("MISMATCH"));

        mvc.perform(get("/api/admin/reconciliation/runs").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].runId").value(runId))
                .andExpect(jsonPath("$.items[0].trigger").value("MANUAL"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));

        mvc.perform(get("/api/admin/reconciliation/runs/{id}/mismatches", runId).header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.sourceId == " + billId + ")].type").value(hasItem("MISSING_ENTRY")))
                .andExpect(jsonPath("$.items[?(@.sourceId == " + billId + ")].sourceType").value(hasItem("PREMIUM_BILL")))
                .andExpect(jsonPath("$.items[?(@.sourceId == " + billId + ")].expected.amount").value(hasItem(50000)))
                .andExpect(jsonPath("$.items[?(@.sourceId == " + billId + ")].expected.contractId").value(hasItem((int) contractId)))
                .andExpect(jsonPath("$.items[?(@.sourceId == " + billId + ")].actual.amount").value(hasItem((Object) null)));

        mvc.perform(get("/api/admin/reconciliation/contracts").param("onlyMismatch", "true")
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.contractId == " + contractId + ")].paidBillTotal").value(hasItem(50000)))
                .andExpect(jsonPath("$.items[?(@.contractId == " + contractId + ")].ledgerIncomeTotal").value(hasItem(0)))
                .andExpect(jsonPath("$.items[?(@.contractId == " + contractId + ")].difference").value(hasItem(50000)))
                .andExpect(jsonPath("$.items[?(@.contractId == " + contractId + ")].matched").value(hasItem(false)));
    }

    @Test
    void recordedIncomeMakesContractMatchAndRunDoesNotModifyLedger() throws Exception {
        ledger.recordPremiumIncome(billId);
        Integer ledgerRows = jdbc.queryForObject("SELECT count(*) FROM ledger", Integer.class);

        mvc.perform(post("/api/admin/reconciliation/run").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger", Integer.class)).isEqualTo(ledgerRows);

        mvc.perform(get("/api/admin/reconciliation/contracts").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.contractId == " + contractId + ")].ledgerIncomeTotal").value(hasItem(50000)))
                .andExpect(jsonPath("$.items[?(@.contractId == " + contractId + ")].matched").value(hasItem(true)));
        mvc.perform(get("/api/admin/reconciliation/contracts").param("onlyMismatch", "true")
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].contractId").value(not(hasItem((int) contractId))));
    }

    @Test
    void balancedRunReportsTotalsAndPassedChecks() throws Exception {
        ledger.recordPremiumIncome(billId);
        // 다른 테스트 클래스가 커밋한 데이터가 없도록 이 클래스는 전용 컨테이너를 사용한다.
        mvc.perform(post("/api/admin/reconciliation/run").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BALANCED"))
                .andExpect(jsonPath("$.mismatchCount").value(0))
                .andExpect(jsonPath("$.premiumInTotal").value(50000))
                .andExpect(jsonPath("$.claimOutTotal").value(0))
                .andExpect(jsonPath("$.balance").value(50000))
                .andExpect(jsonPath("$.checks[?(@.passed == false)]").isEmpty());
    }

    @Test
    void missingRunsReturnNotFound() throws Exception {
        jdbc.execute("DELETE FROM reconciliation_issue");
        jdbc.execute("DELETE FROM reconciliation_run");
        mvc.perform(get("/api/admin/reconciliation").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECONCILIATION_RUN_NOT_FOUND"));
        mvc.perform(get("/api/admin/reconciliation/runs/{id}/mismatches", 999_999L)
                        .header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECONCILIATION_RUN_NOT_FOUND"));
        mvc.perform(get("/api/admin/reconciliation/runs").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void invalidPagingIsBadRequest() throws Exception {
        mvc.perform(get("/api/admin/reconciliation/runs").param("size", "0").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get("/api/admin/reconciliation/runs").param("page", "-1").header(HttpHeaders.AUTHORIZATION, admin()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminCanUseReconciliationApis() throws Exception {
        mvc.perform(get("/api/admin/reconciliation"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/reconciliation/run").header(HttpHeaders.AUTHORIZATION, customer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/admin/reconciliation/contracts").header(HttpHeaders.AUTHORIZATION, customer()))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reconciliation_run WHERE trigger_type = 'MANUAL'",
                Integer.class)).isZero();
    }

    private String admin() {
        return "Bearer " + jwtProvider.issue(new LoginUser(STAFF_ID, "admin@test.local", Role.ADMIN));
    }

    private String customer() {
        return "Bearer " + jwtProvider.issue(new LoginUser(8L, "customer@test.local", Role.CUSTOMER));
    }
}
