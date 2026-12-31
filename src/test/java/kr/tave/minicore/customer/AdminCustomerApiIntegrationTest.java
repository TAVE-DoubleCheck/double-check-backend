package kr.tave.minicore.customer;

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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 직원용 고객 목록·상세·장부 API. 데이터는 테스트 트랜잭션과 함께 롤백된다 */
@SpringBootTest(properties = "ingest.run-on-startup=false")
@AutoConfigureMockMvc
@Testcontainers
@Transactional
class AdminCustomerApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtProvider jwt;

    @Autowired
    ClockService clock;

    @Autowired
    LedgerService ledger;

    private LocalDate today;
    private long version;
    private long staff;
    private long kim;
    private long lee;

    @BeforeEach
    void setUp() {
        today = clock.today();
        jdbc.update("INSERT INTO product(product_code, short_name, terms_code) VALUES ('T1', '테스트종신', 'T1')");
        version = jdbc.queryForObject("""
                INSERT INTO product_version(product_code, effective_from) VALUES ('T1', DATE '2020-01-01') RETURNING id
                """, Long.class);
        staff = user("검색직원", "cust-staff@test.local", "ADMIN");
        kim = user("김검색", "cust_kim@test.local", "CUSTOMER");
        lee = user("이검색", "custXlee@test.local", "CUSTOMER");
    }

    @Test
    void 목록은_고객만_최근_가입순으로_계약_상태별_건수와_진행중_청구_수를_보여준다() throws Exception {
        long active = contract(kim, "ACTIVE");
        contract(kim, "ACTIVE");
        long terminated = contract(kim, "TERMINATED");
        claim(active, "RECEIVED");
        claim(terminated, "PAID");

        call("/api/admin/customers?q=검색")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[*].customerId", contains((int) lee, (int) kim)))
                .andExpect(jsonPath("$.items[0].contractCount").value(0))
                .andExpect(jsonPath("$.items[1].contractCount").value(3))
                .andExpect(jsonPath("$.items[1].contractsByStatus.ACTIVE").value(2))
                .andExpect(jsonPath("$.items[1].contractsByStatus.TERMINATED").value(1))
                .andExpect(jsonPath("$.items[1].openClaimCount").value(1))
                .andExpect(content().string(not(containsString("비밀해시"))));
    }

    @Test
    void 검색은_이름과_이메일_일부로_되고_특수문자는_글자_그대로_찾는다() throws Exception {
        call("/api/admin/customers?q=CUST_").andExpect(jsonPath("$.items[*].customerId", contains((int) kim)));
        call("/api/admin/customers?q= 이검색 ").andExpect(jsonPath("$.items[*].customerId", contains((int) lee)));
        call("/api/admin/customers?q=%").andExpect(jsonPath("$.total").value(0));
        call("/api/admin/customers?size=1")
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].customerId").value(lee));
    }

    @Test
    void 상세는_그_고객의_계약과_청구만_보여준다() throws Exception {
        long mine = contract(kim, "TERMINATED");
        long others = contract(lee, "ACTIVE");
        bill(mine, 1, "PAID");
        bill(mine, 2, "OVERDUE");
        long paid = claim(mine, "PAID");
        payout(paid);
        claim(others, "RECEIVED");

        call("/api/admin/customers/" + kim)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer.name").value("김검색"))
                .andExpect(jsonPath("$.customer.sex").value("M"))
                .andExpect(jsonPath("$.contracts[*].contractId", contains((int) mine)))
                .andExpect(jsonPath("$.contracts[0].productName").value("테스트종신"))
                .andExpect(jsonPath("$.contracts[0].paidInstallments").value(1))
                .andExpect(jsonPath("$.contracts[0].overdueInstallments").value(1))
                .andExpect(jsonPath("$.contracts[0].totalInstallments").value(120))
                .andExpect(jsonPath("$.claims[*].claimId", contains((int) paid)))
                .andExpect(jsonPath("$.claims[0].payoutAmount").value(50_000_000))
                .andExpect(jsonPath("$.claims[0].payoutStatus").value("PAID"))
                .andExpect(content().string(not(containsString("비밀해시"))));

        call("/api/admin/customers/" + lee)
                .andExpect(jsonPath("$.claims[0].payoutAmount").value(nullValue()))
                .andExpect(jsonPath("$.claims[0].payoutStatus").value(nullValue()));
    }

    @Test
    void 장부는_계약별_원본_합과_장부_합을_비교하고_기록을_최신순으로_보여준다() throws Exception {
        long first = contract(kim, "TERMINATED");
        long second = contract(kim, "ACTIVE");
        ledger.recordPremiumIncome(bill(first, 1, "PAID"));
        ledger.recordPremiumIncome(bill(first, 2, "PAID"));
        long claimId = claim(first, "PAID");
        ledger.recordClaimPayout(payout(claimId));
        ledger.recordPremiumIncome(bill(contract(lee, "ACTIVE"), 1, "PAID"));

        call("/api/admin/customers/" + kim + "/ledger?size=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.throughDate").value(today.toString()))
                .andExpect(jsonPath("$.matched").value(true))
                .andExpect(jsonPath("$.premiumInTotal").value(100_000))
                .andExpect(jsonPath("$.claimOutTotal").value(50_000_000))
                .andExpect(jsonPath("$.contracts[*].contractId", contains((int) second, (int) first)))
                .andExpect(jsonPath("$.contracts[0].paidBillTotal").value(0))
                .andExpect(jsonPath("$.contracts[1].paidBillTotal").value(100_000))
                .andExpect(jsonPath("$.contracts[1].paidPayoutTotal").value(50_000_000))
                .andExpect(jsonPath("$.entries.total").value(3))
                .andExpect(jsonPath("$.entries.items[*].type", contains("CLAIM_OUT", "PREMIUM_IN")))
                .andExpect(jsonPath("$.entries.items[0].claimId").value(claimId))
                .andExpect(jsonPath("$.entries.items[0].installmentNo").value(nullValue()))
                .andExpect(jsonPath("$.entries.items[1].installmentNo").value(2));
    }

    @Test
    void 납부했는데_장부에_없으면_불일치로_보인다() throws Exception {
        bill(contract(kim, "ACTIVE"), 1, "PAID");
        call("/api/admin/customers/" + kim + "/ledger")
                .andExpect(jsonPath("$.matched").value(false))
                .andExpect(jsonPath("$.contracts[0].matched").value(false))
                .andExpect(jsonPath("$.contracts[0].paidBillTotal").value(50_000))
                .andExpect(jsonPath("$.contracts[0].premiumInTotal").value(0));
    }

    @Test
    void 지급했는데_장부에_없어도_불일치로_보인다() throws Exception {
        payout(claim(contract(kim, "TERMINATED"), "PAID"));
        call("/api/admin/customers/" + kim + "/ledger")
                .andExpect(jsonPath("$.matched").value(false))
                .andExpect(jsonPath("$.contracts[0].claimOutTotal").value(0));
    }

    @Test
    void 없는_고객과_직원_계정은_404() throws Exception {
        for (String path : new String[]{"/999999999", "/" + staff, "/999999999/ledger", "/" + staff + "/ledger"}) {
            call("/api/admin/customers" + path)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("CUSTOMER_NOT_FOUND"));
        }
    }

    @Test
    void 고객은_403_로그인하지_않으면_401_잘못된_페이지는_400() throws Exception {
        String customer = "Bearer " + jwt.issue(new LoginUser(kim, "cust_kim@test.local", Role.CUSTOMER));
        for (String path : new String[]{"", "/" + kim, "/" + kim + "/ledger"}) {
            mvc.perform(get("/api/admin/customers" + path).header(HttpHeaders.AUTHORIZATION, customer))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/admin/customers" + path)).andExpect(status().isUnauthorized());
        }
        call("/api/admin/customers?size=101").andExpect(status().isBadRequest());
    }

    // ── 준비 ──

    private ResultActions call(String path) throws Exception {
        String token = "Bearer " + jwt.issue(new LoginUser(staff, "cust-staff@test.local", Role.ADMIN));
        int mark = path.indexOf("?q=");
        // 검색어의 % 가 URL 인코딩으로 해석되지 않게 파라미터로 넘긴다
        return mvc.perform((mark < 0 ? get(path) : get(path.substring(0, mark)).param("q", path.substring(mark + 3)))
                .header(HttpHeaders.AUTHORIZATION, token));
    }

    private long user(String name, String email, String role) {
        return jdbc.queryForObject("""
                INSERT INTO users(email, password_hash, name, birth_date, sex, role)
                VALUES (?, '비밀해시', ?, DATE '1996-01-01', 'M', ?) RETURNING id
                """, Long.class, email, name, role);
    }

    private long contract(long userId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO contract(user_id, version_id, sex, insurance_age, insured_amount, monthly_premium,
                    pay_term_plan_type, pay_term_plan_value, pay_term_years, insure_term_code,
                    applied_on, contract_date, billing_day, status, beneficiary_name, beneficiary_relation)
                VALUES (?, ?, 'M', 30, 50000000, 50000, 'FIXED_YEARS', 10, 10, '99', ?, ?, 1, ?, '수익자', 'SPOUSE')
                RETURNING id
                """, Long.class, userId, version, today.minusMonths(2), today.minusMonths(2), status);
    }

    private long bill(long contractId, int no, String status) {
        boolean paid = status.equals("PAID");
        return jdbc.queryForObject("""
                INSERT INTO premium_bill(contract_id, installment_no, due_date, grace_end_date, amount,
                    status, paid_on, paid_channel)
                VALUES (?, ?, ?, ?, 50000, ?, ?, ?) RETURNING id
                """, Long.class, contractId, no, today, today.plusMonths(2), status,
                paid ? java.sql.Date.valueOf(today) : null, paid ? "ONLINE" : null);
    }

    /** 사망 청구 */
    private long claim(long contractId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO claim(contract_id, type, status, accident_date, claimant_name, claimant_relation,
                    intake_channel, created_by, received_on, decided_on)
                VALUES (?, 'DEATH', ?, ?, '수익자', 'SPOUSE', 'STAFF', ?, ?, ?) RETURNING id
                """, Long.class, contractId, status, today, staff, today,
                status.equals("PAID") ? java.sql.Date.valueOf(today) : null);
    }

    private long payout(long claimId) {
        return jdbc.queryForObject("""
                INSERT INTO payout(claim_id, amount, status, approved_on, paid_on, paid_by)
                VALUES (?, 50000000, 'PAID', ?, ?, ?) RETURNING id
                """, Long.class, claimId, today, today, staff);
    }
}
