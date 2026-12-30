package kr.tave.minicore.product.api;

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
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 상품 목록·상세의 화면용 필드 (API v0.5 C1·C2): 상품군, 가입 종류, 해약환급금 유형, 버튼 노출 여부.
 * 상품군은 공공 API에 없어 reference_seed가 채우므로 두 시드를 모두 넣고 검증한다.
 */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class ProductFieldsIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        ClockService fixedClockService() {
            return () -> LocalDate.parse("2026-11-27");
        }
    }

    @Autowired
    MockMvc mvc;

    private static boolean seeded = false;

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
    void 목록_전체는_9건이고_상품군이_실린다() throws Exception {
        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(9)))
                .andExpect(jsonPath("$[?(@.category == 'WHOLE_LIFE')]", hasSize(8)))
                .andExpect(jsonPath("$[?(@.category == 'DISEASE')]", hasSize(1)));
    }

    @Test
    void 목록_category_필터는_그_상품군만_돌려준다() throws Exception {
        mvc.perform(get("/api/products").param("category", "WHOLE_LIFE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(8)))
                .andExpect(jsonPath("$[*].category", everyItem(is("WHOLE_LIFE"))));
        mvc.perform(get("/api/products").param("category", "DISEASE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].productCode").value("4007200"));
    }

    @Test
    void 목록_없는_category는_400() throws Exception {
        mvc.perform(get("/api/products").param("category", "CANCER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 목록_종신_4종만_가입종류와_환급금유형이_있고_시뮬레이션을_지원한다() throws Exception {
        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.simulationSupported == true)]", hasSize(4)))
                .andExpect(jsonPath("$[?(@.productCode == '4008400')].joinType").value("GENERAL"))
                .andExpect(jsonPath("$[?(@.productCode == '4008400')].surrenderType").value("STANDARD"))
                .andExpect(jsonPath("$[?(@.productCode == '4008300')].joinType").value("GENERAL"))
                .andExpect(jsonPath("$[?(@.productCode == '4008300')].surrenderType").value("HALF"))
                .andExpect(jsonPath("$[?(@.productCode == '4008600')].joinType").value("SIMPLIFIED"))
                .andExpect(jsonPath("$[?(@.productCode == '4008600')].surrenderType").value("STANDARD"))
                .andExpect(jsonPath("$[?(@.productCode == '4008500')].joinType").value("SIMPLIFIED"))
                .andExpect(jsonPath("$[?(@.productCode == '4008500')].surrenderType").value("HALF"))
                // 당뇨안심·만기형은 유형 구분이 없다
                .andExpect(jsonPath("$[?(@.productCode == '4007200')].simulationSupported").value(false))
                .andExpect(jsonPath("$[?(@.joinType == null && @.surrenderType == null)]", hasSize(5)));
    }

    @Test
    void 상세_종신_표준형은_버튼_세_개_중_시뮬레이션과_예시표가_켜진다() throws Exception {
        mvc.perform(get("/api/products/4008400"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("WHOLE_LIFE"))
                .andExpect(jsonPath("$.joinType").value("GENERAL"))
                .andExpect(jsonPath("$.surrenderType").value("STANDARD"))
                .andExpect(jsonPath("$.simulationSupported").value(true))
                .andExpect(jsonPath("$.surrenderExampleAvailable").value(true))
                // 이 테스트는 요약 시드를 넣지 않는다 (요약이 있을 때는 ProductSummaryIntegrationTest)
                .andExpect(jsonPath("$.summaryAvailable").value(false));
    }

    @Test
    void 상세_당뇨안심은_시뮬레이션은_없고_예시표는_있다() throws Exception {
        mvc.perform(get("/api/products/4007200"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("DISEASE"))
                .andExpect(jsonPath("$.joinType").value(nullValue()))
                .andExpect(jsonPath("$.surrenderType").value(nullValue()))
                .andExpect(jsonPath("$.simulationSupported").value(false))
                .andExpect(jsonPath("$.surrenderExampleAvailable").value(true))
                .andExpect(jsonPath("$.summaryAvailable").value(false));
    }

    @Test
    void 상세_만기형은_예시표_데이터가_없다() throws Exception {
        mvc.perform(get("/api/products/4008700"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("WHOLE_LIFE"))
                .andExpect(jsonPath("$.simulationSupported").value(false))
                .andExpect(jsonPath("$.surrenderExampleAvailable").value(false));
    }
}
