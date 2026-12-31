package kr.tave.minicore.ingest;

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 직원 적재 실행·이력 API. 공공 API는 가짜 응답(Fixtures)이고 DB는 실제 PostgreSQL이다. */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=secret+key/==",
        "ingest.call-interval-ms=0",
        "ingest.premium.age-min=30",
        "ingest.premium.age-max=30",
        "ingest.product-queries[0]=하나로"
})
@AutoConfigureMockMvc
@Testcontainers
class AdminIngestApiIntegrationTest {

    private static final LoginUser STAFF = new LoginUser(7L, "staff@test.local", Role.ADMIN);
    private static final LoginUser CUSTOMER = new LoginUser(8L, "customer@test.local", Role.CUSTOMER);

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @MockitoBean
    PublicApiClient client;

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtProvider jwt;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    IngestRunService service;

    /** 적재를 첫 호출에서 붙잡아 두는 문. 기본은 열려 있다 */
    private volatile CountDownLatch gate = new CountDownLatch(0);

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE coverage, premium_rate, product_version, product, raw_api_response, ingest_log, ingest_run"
                + " RESTART IDENTITY CASCADE");
        jdbc.update("UPDATE system_clock SET business_date = DATE '2026-10-27' WHERE business_date < DATE '2026-10-27'");
        stub(false);
    }

    @AfterEach
    void finishRunning() throws Exception {
        gate.countDown();
        awaitIdle();
    }

    private void stub(boolean failPremium) {
        doAnswer(inv -> {
            String url = inv.getArgument(0);
            Map<String, String> params = inv.getArgument(2);
            if (url.contains("TermsView")) {
                assertThat(gate.await(20, TimeUnit.SECONDS)).isTrue();
                return Fixtures.read("terms_hanaro_real.json");
            }
            if (url.contains("FeeCalculation")) {
                if (failPremium) {
                    throw new IllegalStateException("연결 실패 serviceKey=secret+key/== / secret%2Bkey%2F%3D%3D");
                }
                return "M".equals(params.get("SEX_S1"))
                        ? Fixtures.read("premium_hanaro_30M_SYNTHETIC.json") : Fixtures.EMPTY_RESPONSE;
            }
            return Fixtures.read("coverage_page1_real.json");
        }).when(client).get(anyString(), anyString(), anyMap());
    }

    @Test
    void 실행하면_바로_202로_응답하고_끝나면_이력에_결과가_남는다() throws Exception {
        gate = new CountDownLatch(1);
        mvc.perform(as(post("/api/admin/ingest"), STAFF))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.runId").value(1))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.triggerType").value("MANUAL"))
                .andExpect(jsonPath("$.requestedBy").value(7))
                .andExpect(jsonPath("$.finishedAt").value(nullValue()));
        gate.countDown();
        awaitIdle();

        mvc.perform(as(get("/api/admin/ingest/logs"), STAFF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].status").value("SUCCESS"))
                .andExpect(jsonPath("$.items[0].finishedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].message", containsString("[적재 리포트]")))
                .andExpect(jsonPath("$.items[0].apis[*].api", contains("TERMS", "PREMIUM", "COVERAGE")))
                .andExpect(jsonPath("$.items[0].apis[*].callCount", contains(1, 2, 1)))
                .andExpect(jsonPath("$.items[0].apis[1].rowCount").value(16));
        assertThat(count("product")).isEqualTo(8);
    }

    @Test
    void 실행_중에_또_누르면_409이고_기록이_늘지_않는다() throws Exception {
        gate = new CountDownLatch(1);
        mvc.perform(as(post("/api/admin/ingest"), STAFF)).andExpect(status().isAccepted());
        mvc.perform(as(post("/api/admin/ingest"), STAFF))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INGEST_ALREADY_RUNNING"));
        assertThat(count("ingest_run")).isEqualTo(1);
    }

    @Test
    void 직원_여덟_명이_동시에_눌러도_한_번만_실행된다() throws Exception {
        gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch ready = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    ready.await();
                    return mvc.perform(as(post("/api/admin/ingest"), STAFF)).andReturn().getResponse().getStatus();
                }));
            }
            ready.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> r : results) {
                statuses.add(r.get(20, TimeUnit.SECONDS));
            }
            assertThat(statuses).containsOnly(202, 409);
            assertThat(statuses.stream().filter(s -> s == 202)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("ingest_run")).isEqualTo(1);
    }

    @Test
    void 두_번_실행해도_상품_데이터는_늘지_않고_이력은_최신순으로_쌓인다() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(as(post("/api/admin/ingest"), STAFF)).andExpect(status().isAccepted());
            awaitIdle();
        }
        assertThat(count("premium_rate")).isEqualTo(16);
        mvc.perform(as(get("/api/admin/ingest/logs").param("size", "1"), STAFF))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].runId").value(2));
    }

    @Test
    void 실패하면_상품은_그대로이고_원인은_남되_인증키는_가려지고_다시_실행할_수_있다() throws Exception {
        stub(true);
        mvc.perform(as(post("/api/admin/ingest"), STAFF)).andExpect(status().isAccepted());
        awaitIdle();
        mvc.perform(as(get("/api/admin/ingest/logs"), STAFF))
                .andExpect(jsonPath("$.items[0].status").value("FAILED"))
                .andExpect(jsonPath("$.items[0].message", containsString("연결 실패")))
                .andExpect(jsonPath("$.items[0].message", not(containsString("secret"))));
        assertThat(count("product")).isZero();

        stub(false);
        mvc.perform(as(post("/api/admin/ingest"), STAFF)).andExpect(status().isAccepted());
        awaitIdle();
        assertThat(count("product")).isEqualTo(8);
    }

    @Test
    void 서버가_도중에_꺼져_남은_실행은_기동할_때_실패로_정리돼_다음_적재를_막지_않는다() throws Exception {
        jdbc.update("INSERT INTO ingest_run (trigger_type, business_date) VALUES ('STARTUP', DATE '2026-10-27')");
        jdbc.update("INSERT INTO ingest_log (api, ingest_run_id) VALUES ('TERMS', 1)");
        mvc.perform(as(post("/api/admin/ingest"), STAFF)).andExpect(status().isConflict());

        service.cleanUpInterrupted();

        assertThat(jdbc.queryForObject("SELECT status FROM ingest_run WHERE id = 1", String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT status FROM ingest_log WHERE id = 1", String.class)).isEqualTo("FAILED");
        mvc.perform(as(post("/api/admin/ingest"), STAFF)).andExpect(status().isAccepted());
    }

    @Test
    void 고객은_403_로그인하지_않으면_401() throws Exception {
        mvc.perform(as(post("/api/admin/ingest"), CUSTOMER)).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/admin/ingest/logs"), CUSTOMER)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/ingest")).andExpect(status().isUnauthorized());
        assertThat(count("ingest_run")).isZero();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, LoginUser who) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who));
    }

    private void awaitIdle() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (jdbc.queryForObject("SELECT count(*) FROM ingest_run WHERE status = 'RUNNING'", Long.class) > 0) {
            assertThat(System.nanoTime()).as("적재가 20초 안에 끝나지 않음").isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }
}
