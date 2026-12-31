package kr.tave.minicore.product.clause;

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.claim.domain.ClaimEventCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 약관 조항 조회를 실제 시드(reference_seed) 위에서 검증한다 */
@SpringBootTest(properties = "ingest.run-on-startup=false")
@AutoConfigureMockMvc
@Testcontainers
class PolicyClauseApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static boolean seeded = false;

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtProvider jwt;

    @BeforeEach
    void loadSeed() throws Exception {
        if (seeded) {
            return;
        }
        for (String file : new String[] {"product_seed.sql", "reference_seed.sql"}) {
            postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/" + file)), "/tmp/" + file);
            var result = postgres.execInContainer(
                    "psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                    "-v", "ON_ERROR_STOP=1", "-f", "/tmp/" + file);
            assertThat(result.getExitCode()).as("%s 복원 실패: %s", file, result.getStderr()).isZero();
        }
        seeded = true;
    }

    @Test
    void 요청한_순서대로_조항_번호와_쉬운_설명과_원문을_준다() throws Exception {
        clauses("CONTRACT_LAPSED,PREMIUM_WAIVED,DEATH_PAID,CONTRACT_LAPSED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].eventCode", contains("CONTRACT_LAPSED", "PREMIUM_WAIVED", "DEATH_PAID")))
                .andExpect(jsonPath("$[0].clauseId").value("ART28_1"))
                .andExpect(jsonPath("$[0].reference").value("제28조 제1항"))
                .andExpect(jsonPath("$[0].title").value("보험료 미납 시 유예기간과 해지(실효)"))
                .andExpect(jsonPath("$[0].originalText", containsString("유예기간")))
                .andExpect(jsonPath("$[1].plainSummary", containsString("50% 이상")))
                .andExpect(jsonPath("$[1].sourcePage").value(53))
                .andExpect(jsonPath("$[2].reference", containsString("별표1")));
    }

    @Test
    void 청구_API가_쓰는_이름표는_전부_조회된다() throws Exception {
        String all = Arrays.stream(ClaimEventCode.values()).map(Enum::name).collect(Collectors.joining(","));
        clauses(all).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(ClaimEventCode.values().length)));
    }

    @Test
    void 빈_목록은_빈_결과이고_생략하면_전체다() throws Exception {
        clauses("").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        clauses(null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(16)))
                .andExpect(jsonPath("$[0].clauseId").value("ART4_1"))
                .andExpect(jsonPath("$[15].clauseId").value("ANNEX4"));
    }

    @Test
    void 없는_이름표가_섞이면_404로_무엇이_없는지_알려준다() throws Exception {
        clauses("PREMIUM_WAIVED,NO_SUCH_CODE")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CLAUSE_NOT_FOUND"))
                .andExpect(jsonPath("$.message", containsString("NO_SUCH_CODE")));
    }

    @Test
    void 로그인하지_않으면_401() throws Exception {
        mvc.perform(get("/api/policy-clauses")).andExpect(status().isUnauthorized());
    }

    private ResultActions clauses(String eventCodes) throws Exception {
        var request = get("/api/policy-clauses").header(HttpHeaders.AUTHORIZATION,
                "Bearer " + jwt.issue(new LoginUser(1L, "clause@test.local", Role.CUSTOMER)));
        return mvc.perform(eventCodes == null ? request : request.param("eventCodes", eventCodes));
    }
}
