package kr.tave.minicore.contract.surrender;

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.clock.ClockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 내 계약 해약 예상. 상품요약서 예시 조건(1종 표준형, 남 40세, 1,000만 원, 30년납, 월 18,190원)과
 * 같은 계약을 직접 넣고, 업무 날짜를 바꿔 가며 공시값과 비교한다. 계약일은 모두 2026-12-01.
 */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class SurrenderEstimateIntegrationTest {

    private static final LocalDate CONTRACT_DATE = LocalDate.of(2026, 12, 1);
    private static final long PREMIUM = 18_190L;
    private static LocalDate today = CONTRACT_DATE;

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @TestConfiguration
    static class MovableClock {
        @Bean
        @Primary
        ClockService movableClockService() {
            return () -> today;
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtProvider jwtProvider;

    private static boolean seeded = false;

    private long me;

    @BeforeEach
    void setUp() throws Exception {
        if (!seeded) {
            for (String file : new String[] {"product_seed.sql", "reference_seed.sql"}) {
                postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/" + file)), "/tmp/" + file);
                var result = postgres.execInContainer(
                        "psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                        "-v", "ON_ERROR_STOP=1", "-f", "/tmp/" + file);
                assertThat(result.getExitCode()).as("%s 복원 실패: %s", file, result.getStderr()).isZero();
            }
            seeded = true;
        }
        me = insertUser();
    }

    @Test
    void 예시_조건과_같은_계약은_3년_시점에_공시_금액이_나온다() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 30);
        paidBills(contract, 36);
        today = CONTRACT_DATE.plusYears(3).minusDays(1);

        estimate(contract)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.basis").value("EXAMPLE_EXACT"))
                .andExpect(jsonPath("$.exampleCondition.age").value(40))
                .andExpect(jsonPath("$.now.paidInstallments").value(36))
                .andExpect(jsonPath("$.now.paidTotal").value(654_840))
                .andExpect(jsonPath("$.now.amount").value(372_710))
                .andExpect(jsonPath("$.now.rate").value(56.9))
                .andExpect(jsonPath("$.now.difference").value(-282_130))
                .andExpect(jsonPath("$.now.description").value(
                        "지금까지 654,840원을 냈어요. 지금 해약하면 372,710원을 돌려받아요. 낸 돈보다 282,130원 적어요."))
                // 지금으로 본 3년은 나중 목록에 다시 나오지 않는다
                .andExpect(jsonPath("$.later[*].elapsedYears", contains(5, 7, 10, 20, 30)))
                .andExpect(jsonPath("$.later[0].date").value("2031-12-01"))
                .andExpect(jsonPath("$.later[0].amount").value(848_610))
                .andExpect(jsonPath("$.later[4].amount").value(6_680_600))
                .andExpect(jsonPath("$.later[4].difference").value(132_200))
                .andExpect(jsonPath("$.later[4].description").value(
                        "30년 후 해약하면 6,680,600원을 돌려받아요. 낸 돈보다 132,200원 많아요."));
    }

    @Test
    void 공시_시점_사이에는_금액을_만들지_않고_앞뒤_시점을_준다() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 30);
        paidBills(contract, 28);
        today = LocalDate.of(2029, 3, 10); // 2년 3개월

        estimate(contract)
                .andExpect(jsonPath("$.now.elapsedMonths").value(27))
                .andExpect(jsonPath("$.now.paidTotal").value(28 * PREMIUM))
                .andExpect(jsonPath("$.now.amount").value(nullValue()))
                .andExpect(jsonPath("$.now.rate").value(nullValue()))
                .andExpect(jsonPath("$.now.previousPoint.elapsedYears").value(1))
                .andExpect(jsonPath("$.later[0].elapsedYears").value(3))
                .andExpect(jsonPath("$.now.description", containsString("1년 0.0%, 3년 56.9%")));
    }

    @Test
    void 가입_직후에는_지난_시점이_없다() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 30);
        paidBills(contract, 1);
        today = CONTRACT_DATE;

        estimate(contract)
                .andExpect(jsonPath("$.now.elapsedMonths").value(0))
                .andExpect(jsonPath("$.now.paidTotal").value(PREMIUM))
                .andExpect(jsonPath("$.now.previousPoint").value(nullValue()))
                .andExpect(jsonPath("$.later[*].elapsedYears", contains(1, 3, 5, 7, 10, 20, 30)));
    }

    @Test
    void 자동이체로_다음_회차까지_낸_날은_공시_시점으로_보지_않는다() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 30);
        paidBills(contract, 37);
        today = CONTRACT_DATE.plusYears(3);

        estimate(contract)
                .andExpect(jsonPath("$.now.amount").value(nullValue()))
                .andExpect(jsonPath("$.now.previousPoint.elapsedYears").value(3))
                .andExpect(jsonPath("$.now.previousPoint.amount").value(372_710))
                .andExpect(jsonPath("$.later[0].elapsedYears").value(5));
    }

    @Test
    void 미납이_있으면_공시_시점이어도_금액을_주지_않는다() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 30);
        paidBills(contract, 35);
        jdbc.update("""
                INSERT INTO premium_bill (contract_id, installment_no, due_date, grace_end_date, amount, status)
                VALUES (?, 36, DATE '2029-11-01', DATE '2030-01-31', ?, 'OVERDUE')""", contract, PREMIUM);
        today = CONTRACT_DATE.plusYears(3).minusDays(1);

        estimate(contract)
                .andExpect(jsonPath("$.now.hasOverdue").value(true))
                .andExpect(jsonPath("$.now.paidTotal").value(35 * PREMIUM))
                .andExpect(jsonPath("$.now.amount").value(nullValue()));
    }

    @Test
    void 금액이_다른_30년납은_환급률만_준다() throws Exception {
        long contract = contract("ACTIVE", 20_000_000, 30);
        paidBills(contract, 1);
        today = CONTRACT_DATE;

        estimate(contract)
                .andExpect(jsonPath("$.basis").value("REFERENCE_RATE"))
                .andExpect(jsonPath("$.later[1].rate").value(56.9))
                .andExpect(jsonPath("$.later[*].amount", everyItem(nullValue())))
                .andExpect(jsonPath("$.later[1].description", containsString("내 계약의 실제 금액은 달라요")));
    }

    @Test
    void 납입기간이_30년이_아니면_예시_없음() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 20);
        paidBills(contract, 1);
        today = CONTRACT_DATE;

        estimate(contract)
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.basis").value("NOT_AVAILABLE"))
                .andExpect(jsonPath("$.exampleCondition").value(nullValue()))
                .andExpect(jsonPath("$.now.paidTotal").value(PREMIUM))
                .andExpect(jsonPath("$.later[*].elapsedYears", contains(1, 3, 5, 7, 10, 20)))
                .andExpect(jsonPath("$.later[*].rate", everyItem(nullValue())))
                .andExpect(jsonPath("$.now.description", containsString("공시 예시가 없어요")));
    }

    @Test
    void 완납한_계약은_30년_시점_금액이_나오고_나중_시점은_없다() throws Exception {
        long contract = contract("PAID_UP", 10_000_000, 30);
        paidBills(contract, 360);
        today = CONTRACT_DATE.plusYears(30);

        estimate(contract)
                .andExpect(jsonPath("$.now.amount").value(6_680_600))
                .andExpect(jsonPath("$.now.difference").value(132_200))
                .andExpect(jsonPath("$.later", empty()));
    }

    @Test
    void 보여_줄_수_없는_상태는_오류가_아니라_available_false() throws Exception {
        today = CONTRACT_DATE;
        String[][] cases = {{"PENDING", "NOT_STARTED"}, {"LAPSED", "ENDED"}, {"TERMINATED", "ENDED"},
                {"VOID", "ENDED"}, {"PREMIUM_WAIVED", "PREMIUM_WAIVED"}};
        for (String[] c : cases) {
            estimate(contract(c[0], 10_000_000, 30))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.available").value(false))
                    .andExpect(jsonPath("$.unavailableReason").value(c[1]))
                    .andExpect(jsonPath("$.now").value(nullValue()))
                    .andExpect(jsonPath("$.later", empty()));
        }
    }

    @Test
    void 남의_계약은_404_로그인_없이는_401() throws Exception {
        today = CONTRACT_DATE;
        long mine = contract("ACTIVE", 10_000_000, 30);
        me = insertUser();
        estimate(mine).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("CONTRACT_NOT_FOUND"));
        mvc.perform(get("/api/contracts/" + mine + "/surrender-estimate")).andExpect(status().isUnauthorized());
    }

    @Test
    void 조회해도_계약과_청구서와_장부가_바뀌지_않는다() throws Exception {
        long contract = contract("ACTIVE", 10_000_000, 30);
        paidBills(contract, 3);
        today = LocalDate.of(2027, 2, 10);
        String sql = """
                SELECT (SELECT status || lock_version FROM contract WHERE id = ?)
                    || (SELECT count(*) FROM premium_bill) || '/' || (SELECT count(*) FROM ledger)""";
        String before = jdbc.queryForObject(sql, String.class, contract);
        estimate(contract).andExpect(status().isOk());
        assertThat(jdbc.queryForObject(sql, String.class, contract)).isEqualTo(before);
    }

    private ResultActions estimate(long contractId) throws Exception {
        String token = jwtProvider.issue(new LoginUser(me, "u" + me + "@test.local", Role.CUSTOMER));
        return mvc.perform(get("/api/contracts/" + contractId + "/surrender-estimate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private long insertUser() {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', '테스트', DATE '1986-10-01', 'M', 'CUSTOMER') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local");
    }

    /** 1종 표준형(4008400), 남 40세 계약 */
    private long contract(String status, long amount, int payTermYears) {
        boolean noDate = status.equals("PENDING") || status.equals("VOID");
        return jdbc.queryForObject("""
                INSERT INTO contract (user_id, version_id, sex, insurance_age, insured_amount, monthly_premium,
                                      pay_term_plan_type, pay_term_plan_value, pay_term_years, insure_term_code,
                                      applied_on, contract_date, billing_day, status,
                                      beneficiary_name, beneficiary_relation)
                VALUES (?, (SELECT id FROM product_version WHERE product_code = '4008400'), 'M', 40, ?, ?,
                        'FIXED_YEARS', ?, ?, '99', DATE '2026-12-01', %s, ?, '이수익', 'SPOUSE')
                RETURNING id
                """.formatted(noDate ? "NULL, NULL" : "DATE '2026-12-01', 1"), Long.class,
                me, amount, PREMIUM, payTermYears, payTermYears, status);
    }

    /** 1회차부터 count회차까지 매달 1일에 납부 완료 */
    private void paidBills(long contractId, int count) {
        jdbc.update("""
                INSERT INTO premium_bill (contract_id, installment_no, due_date, grace_end_date, amount, status,
                                          paid_on, paid_channel)
                SELECT ?, n, d, d + 60, ?, 'PAID', d, 'AUTO_DEBIT'
                  FROM (SELECT n, (DATE '2026-12-01' + make_interval(months => n - 1))::date AS d
                          FROM generate_series(1, ?) AS n) s""", contractId, PREMIUM, count);
    }
}
