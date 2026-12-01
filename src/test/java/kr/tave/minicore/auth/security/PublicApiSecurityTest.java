package kr.tave.minicore.auth.security;

import kr.tave.securityfixture.PublicApiProbeController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PublicApiProbeController.class)
@Import({SecurityConfig.class, PublicApiProbeController.class})
@EnableConfigurationProperties(AuthProperties.class)
class PublicApiSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean JwtProvider jwtProvider;

    @ParameterizedTest
    @ValueSource(strings = {"/api/products", "/api/products/security-probe",
            "/api/simulator", "/api/simulator/security-probe"})
    void productAndSimulatorGetArePublic(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    void recommendationCalculationPostIsPublic() throws Exception {
        mvc.perform(post("/api/recommendations")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @CsvSource({"POST,/api/products", "PUT,/api/products/security-probe",
            "DELETE,/api/products/security-probe", "POST,/api/simulator",
            "PATCH,/api/simulator/security-probe", "DELETE,/api/simulator/security-probe",
            "GET,/api/recommendations", "PUT,/api/recommendations", "DELETE,/api/recommendations",
            "POST,/api/recommendations/security-probe", "POST,/api/me/recommendations",
            "GET,/api/me/recommendations", "GET,/api/me/wishlist"})
    void publicRulesDoNotExposeOtherMethodsOrPrivateRoutes(String method, String path) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void customerStillAccessesOwnAuthenticatedRoutes() throws Exception {
        mvc.perform(get("/api/me/wishlist").with(user("customer").roles("CUSTOMER")))
                .andExpect(status().isOk());
    }

    @Test
    void adminRoutesRemainRestricted() throws Exception {
        mvc.perform(get("/api/admin/security-probe"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/security-probe").with(user("customer").roles("CUSTOMER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/admin/security-probe").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
    }
}
