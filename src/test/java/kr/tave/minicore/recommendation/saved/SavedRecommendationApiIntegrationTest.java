package kr.tave.minicore.recommendation.saved;

// 추천 저장 API 통합 테스트 (N5~N7).
// 추천 계산(N4, 경진)은 아직 없으므로 테스트용 가짜 계산기를 연결한다. 확인하는 것:
//  - 건강 정보가 있으면 계산을 부르기 전에 400, 저장 없음
//  - 계산은 항상 건강 정보 없이 호출, 결과 savable=false면 409
//  - 입력 조건 + ruleVersion + 순위가 저장되고, 내 것만 목록·상세로 보인다

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class SavedRecommendationApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final String P1 = "T000041";
    private static final String P2 = "T000042";

    /** 가짜 계산기가 마지막으로 받은 요청 (건강 정보 없이 불렀는지 확인) */
    static final AtomicReference<RecommendationCalculator.Request> LAST_REQUEST = new AtomicReference<>();
    /** 가짜 계산 결과의 savable 값 */
    static final AtomicBoolean SAVABLE = new AtomicBoolean(true);

    @TestConfiguration
    static class FakeCalculator {
        @Bean
        RecommendationCalculator fakeRecommendationCalculator() {
            return request -> {
                LAST_REQUEST.set(request);
                return new RecommendationCalculator.Result("v0", false, SAVABLE.get(),
                        List.of(new RecommendationCalculator.Item(1, P1, 16_580L,
                                        List.of("PURPOSE_DEATH", "TYPE_50_KEEP_TO_END"),
                                        List.of("가족 대비 사망 보장을 원하셔서 종신보험을 먼저 보여 드려요",
                                                "끝까지 낼 계획이면 50%지급형이 유리해요 (예시 조건 기준)")),
                                new RecommendationCalculator.Item(2, P2, 18_190L,
                                        List.of("PURPOSE_DEATH"), List.of("가족 대비 사망 보장을 원하셔서 종신보험을 먼저 보여 드려요"))),
                        List.of(new RecommendationCalculator.Excluded("4007200", List.of("EXCLUDED_BUDGET"))));
            };
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtProvider jwtProvider;

    private long me;

    @BeforeEach
    void setUp() {
        LAST_REQUEST.set(null);
        SAVABLE.set(true);
        for (String code : List.of(P1, P2)) {
            jdbc.update("""
                    INSERT INTO product (product_code, short_name, terms_code) VALUES (?, ?, ?)
                    ON CONFLICT DO NOTHING
                    """, code, "(테스트)추천" + code, "PT" + code.substring(2));
        }
        me = user();
    }

    @Test
    void 저장하면_입력_조건과_규칙_버전과_순위가_남고_계산은_건강정보_없이_부른다() throws Exception {
        mvc.perform(as(me, post("/api/me/recommendations")).content(body(null)))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.ruleVersion").value("v0"))
                .andExpect(jsonPath("$.condition.birthDate").value("1986-10-01"))
                .andExpect(jsonPath("$.condition.sex").value("M"))
                .andExpect(jsonPath("$.condition.budgetWon").value(50000))
                .andExpect(jsonPath("$.condition.purpose").value("DEATH"))
                .andExpect(jsonPath("$.condition.keepPlan").value("KEEP_TO_END"))
                .andExpect(jsonPath("$.condition.health").doesNotExist())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].rank").value(1))
                .andExpect(jsonPath("$.items[0].productCode").value(P1))
                .andExpect(jsonPath("$.items[0].monthlyPremium").value(16580))
                .andExpect(jsonPath("$.items[0].reasonCodes[1]").value("TYPE_50_KEEP_TO_END"))
                .andExpect(jsonPath("$.items[0].reasonTexts", hasSize(2)));

        assertThat(LAST_REQUEST.get()).isNotNull();
        assertThat(LAST_REQUEST.get().health()).as("저장할 땐 건강 정보 없이 계산").isNull();

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT birth_date, sex, budget_won, purpose, keep_plan, rule_version FROM recommendation_result WHERE user_id = ?",
                me);
        assertThat(row).containsEntry("purpose", "DEATH").containsEntry("keep_plan", "KEEP_TO_END")
                .containsEntry("rule_version", "v0").containsEntry("budget_won", 50_000L);
        assertThat(row.get("birth_date").toString()).isEqualTo("1986-10-01");
        assertThat(jdbc.queryForList("""
                SELECT i.product_code FROM recommendation_item i JOIN recommendation_result r ON r.id = i.result_id
                WHERE r.user_id = ? ORDER BY i.rank_no""", String.class, me)).containsExactly(P1, P2);
    }

    @Test
    void 건강_정보가_있으면_계산하기_전에_400이고_저장하지_않는다() throws Exception {
        String withHealth = body("{\"medicalHistory\":\"YES\",\"familyHistoryDiabetes\":\"NOT_PROVIDED\"}");
        mvc.perform(as(me, post("/api/me/recommendations")).content(withHealth))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("HEALTH_INFO_NOT_SAVABLE"));

        // 팀 기준 확정 전 기본값: 전부 NOT_PROVIDED여도 health 필드가 있으면 거절
        String allNotProvided = body("{\"medicalHistory\":\"NOT_PROVIDED\",\"familyHistoryDiabetes\":\"NOT_PROVIDED\"}");
        mvc.perform(as(me, post("/api/me/recommendations")).content(allNotProvided))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("HEALTH_INFO_NOT_SAVABLE"));

        assertThat(LAST_REQUEST.get()).as("계산 서비스를 부르지 않음").isNull();
        assertThat(count(me)).isZero();
    }

    @Test
    void 계산_결과가_저장_불가면_409이고_저장하지_않는다() throws Exception {
        SAVABLE.set(false);

        mvc.perform(as(me, post("/api/me/recommendations")).content(body(null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_NOT_SAVABLE"));
        assertThat(count(me)).isZero();
    }

    @Test
    void 같은_조건으로_두_번_저장하면_2건이고_목록은_내_것만_최근_순() throws Exception {
        long other = user();
        mvc.perform(as(other, post("/api/me/recommendations")).content(body(null))).andExpect(status().isCreated());
        mvc.perform(as(me, post("/api/me/recommendations")).content(body(null))).andExpect(status().isCreated());
        String second = mvc.perform(as(me, post("/api/me/recommendations")).content(body(null)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);

        mvc.perform(as(me, get("/api/me/recommendations")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.items[0].id").value(Long.parseLong(second.substring(second.lastIndexOf('/') + 1))))
                .andExpect(jsonPath("$.items[0].productCodes[0]").value(P1))
                .andExpect(jsonPath("$.items[0].ruleVersion").value("v0"));
    }

    @Test
    void 상세는_내_것만_남의_것은_있어도_404() throws Exception {
        String location = mvc.perform(as(me, post("/api/me/recommendations")).content(body(null)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader(HttpHeaders.LOCATION);

        mvc.perform(as(me, get(location)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.condition.purpose").value("DEATH"));

        mvc.perform(as(user(), get(location)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECOMMENDATION_NOT_FOUND"));
        mvc.perform(as(me, get("/api/me/recommendations/999999")))
                .andExpect(status().isNotFound());
    }

    @Test
    void 형식이_틀리면_400_로그인_없으면_401() throws Exception {
        mvc.perform(as(me, post("/api/me/recommendations")).content("""
                        {"birthDate":"1986-10-01","sex":"M","budgetWon":0,"purpose":"DEATH","keepPlan":"KEEP_TO_END"}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(as(me, post("/api/me/recommendations")).content("""
                        {"birthDate":"1986-10-01","sex":"M","budgetWon":50000,"purpose":"RICH","keepPlan":"KEEP_TO_END"}
                        """))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/me/recommendations").contentType(MediaType.APPLICATION_JSON).content(body(null)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/recommendations")).andExpect(status().isUnauthorized());
        assertThat(count(me)).isZero();
    }

    private static String body(String healthJson) {
        String health = healthJson == null ? "" : ",\"health\":" + healthJson;
        return """
                {"birthDate":"1986-10-01","sex":"M","budgetWon":50000,"purpose":"DEATH","keepPlan":"KEEP_TO_END"%s}
                """.formatted(health);
    }

    private MockHttpServletRequestBuilder as(long userId, MockHttpServletRequestBuilder req) {
        String token = jwtProvider.issue(new LoginUser(userId, "u" + userId + "@test.local", Role.CUSTOMER));
        return req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
    }

    private long user() {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', '추천고객', DATE '1986-10-01', 'M', 'CUSTOMER') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local");
    }

    private int count(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM recommendation_result WHERE user_id = ?", Integer.class, userId);
    }
}
