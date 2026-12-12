package kr.tave.minicore.auth.api;

// 마이페이지 API 통합 테스트.
// 실제 회원가입 → 로그인 토큰으로 내 정보 조회, 이메일·비밀번호 변경, 알림 동의를 확인한다.

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class MeApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final String PASSWORD = "password-1234";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper objectMapper;

    private String email;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        email = uniqueEmail();
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"%s","name":"김마이","birthDate":"1996-10-01","sex":"M"}
                        """.formatted(email, PASSWORD)))
                .andExpect(status().isCreated());
        token = login(email, PASSWORD);
    }

    @Test
    void 내_정보에_가입일과_알림_동의_상태가_나온다() throws Exception {
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.name").value("김마이"))
                .andExpect(jsonPath("$.birthDate").value("1996-10-01"))
                .andExpect(jsonPath("$.sex").value("M"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.emailOptIn").value(false))
                .andExpect(jsonPath("$.emailOptInChangedAt").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void 이메일을_바꾸면_새_이메일로_로그인한다() throws Exception {
        String newEmail = uniqueEmail();

        mvc.perform(patch("/api/me/email").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newEmail", newEmail.toUpperCase()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(newEmail));

        login(newEmail, PASSWORD);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 이메일_변경은_현재_비밀번호가_틀리면_400_중복이면_409() throws Exception {
        mvc.perform(patch("/api/me/email").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", "wrong-password", "newEmail", uniqueEmail()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_MISMATCH"));

        String taken = uniqueEmail();
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"%s","name":"다른","birthDate":"1990-01-01","sex":"W"}
                        """.formatted(taken, PASSWORD)))
                .andExpect(status().isCreated());
        mvc.perform(patch("/api/me/email").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newEmail", taken))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_EXISTS"));
    }

    @Test
    void 비밀번호를_바꾸면_새_비밀번호로만_로그인한다() throws Exception {
        mvc.perform(patch("/api/me/password").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", PASSWORD, "newPassword", "new-password-5678"))))
                .andExpect(status().isNoContent());

        login(email, "new-password-5678");
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized());

        mvc.perform(patch("/api/me/password").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("currentPassword", "new-password-5678", "newPassword", "short"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 알림_동의는_값이_바뀔_때만_일시를_기록한다() throws Exception {
        mvc.perform(patch("/api/me/notifications").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"emailOptIn\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailOptIn").value(true))
                .andExpect(jsonPath("$.emailOptInChangedAt").isNotEmpty());
        Object first = jdbc.queryForObject(
                "SELECT email_opt_in_changed_at FROM users WHERE email = ?", Object.class, email);

        // 같은 값을 다시 보내면 일시는 그대로
        mvc.perform(patch("/api/me/notifications").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"emailOptIn\":true}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject(
                "SELECT email_opt_in_changed_at FROM users WHERE email = ?", Object.class, email)).isEqualTo(first);

        mvc.perform(patch("/api/me/notifications").header(HttpHeaders.AUTHORIZATION, bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"emailOptIn\":false}"))
                .andExpect(jsonPath("$.emailOptIn").value(false));
        assertThat(jdbc.queryForObject("SELECT email_opt_in FROM users WHERE email = ?", Boolean.class, email))
                .isFalse();
    }

    @Test
    void 로그인_없이는_401() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/me/notifications").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"emailOptIn\":true}"))
                .andExpect(status().isUnauthorized());
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private String login(String email, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private String json(Map<String, ?> body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    private static String uniqueEmail() {
        return "m-" + UUID.randomUUID() + "@test.local";
    }
}
