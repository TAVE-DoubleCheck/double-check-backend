package kr.tave.minicore.product.example;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 해약환급금 예시표(N2)를 실제 시드 위에서 검증한다. 기대값은 상품요약서 원문. 전부 비로그인 호출. */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class SurrenderExampleIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    /** 상세·시뮬레이터 응답이 실제 날짜에 따라 바뀌지 않게 고정 */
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

    @Autowired
    JdbcTemplate jdbc;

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
    void 당뇨안심_예시_조건과_출처가_실린다() throws Exception {
        mvc.perform(get("/api/products/4007200/surrender-examples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productCode").value("4007200"))
                .andExpect(jsonPath("$.condition.sex").value("M"))
                .andExpect(jsonPath("$.condition.joinAge").value(40))
                .andExpect(jsonPath("$.condition.amount").value(10_000_000))
                .andExpect(jsonPath("$.condition.payTermYears").value(20))
                .andExpect(jsonPath("$.condition.insureTerm").value("80세 만기"))
                .andExpect(jsonPath("$.condition.monthlyPremium").value(18_100))
                .andExpect(jsonPath("$.source.page").value(28))
                .andExpect(jsonPath("$.points[*].elapsedYears", contains(1, 3, 5, 7, 10, 20, 30, 40)));
    }

    @Test
    void 당뇨안심은_완납_뒤에_줄어들고_만기에는_0원이라고_알린다() throws Exception {
        mvc.perform(get("/api/products/4007200/surrender-examples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points[0].description").value("1년 후 해약하면 돌려받는 돈이 없어요."))
                .andExpect(jsonPath("$.points[4].rate").value(63.4))
                .andExpect(jsonPath("$.points[4].difference").value(-795_000))
                .andExpect(jsonPath("$.points[4].paidUp").value(false))
                .andExpect(jsonPath("$.points[4].description")
                        .value("10년 후 해약하면 낸 돈보다 795,000원 적게 돌려받아요."))
                .andExpect(jsonPath("$.points[5].paidUp").value(true))
                .andExpect(jsonPath("$.points[5].amount").value(2_878_200))
                .andExpect(jsonPath("$.points[6].amount").value(2_384_100))
                .andExpect(jsonPath("$.points[7].matured").value(true))
                .andExpect(jsonPath("$.points[7].age").value(80))
                .andExpect(jsonPath("$.points[7].description").value("40년 후 만기(80세)에는 돌려받는 돈이 없어요."))
                .andExpect(jsonPath("$.notices",
                        hasItem("공시된 시점 중 20년 후의 환급금이 가장 많고, 그 뒤로는 줄어들어요.")));
    }

    @Test
    void 종신은_만기가_없고_계속_늘어서_줄어든다는_안내가_없다() throws Exception {
        mvc.perform(get("/api/products/4008400/surrender-examples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.condition.insureTerm").value("종신"))
                .andExpect(jsonPath("$.condition.monthlyPremium").value(18_190))
                .andExpect(jsonPath("$.points[*].matured", everyItem(is(false))))
                .andExpect(jsonPath("$.points[6].elapsedYears").value(30))
                .andExpect(jsonPath("$.points[6].description").value("30년 후 해약하면 낸 돈보다 132,200원 많이 돌려받아요."))
                .andExpect(jsonPath("$.notices", hasItem("공시이율이 연 2.05%로 유지된다고 가정한 금액이에요.")))
                .andExpect(jsonPath("$.notices", not(hasItem(startsWith("공시된 시점 중")))));
    }

    @Test
    void 만기형은_404_없는_상품도_404지만_코드가_다르다() throws Exception {
        mvc.perform(get("/api/products/4008700/surrender-examples"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SURRENDER_EXAMPLE_NOT_FOUND"));
        mvc.perform(get("/api/products/9999999/surrender-examples"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void 상세의_surrenderExampleAvailable과_이_API의_응답이_모든_상품에서_맞는다() throws Exception {
        List<String> codes = jdbc.queryForList("SELECT product_code FROM product", String.class);
        assertThat(codes).hasSize(9);
        for (String code : codes) {
            boolean available = jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM surrender_example_set WHERE product_code = ?)", Boolean.class, code);
            mvc.perform(get("/api/products/" + code))
                    .andExpect(jsonPath("$.surrenderExampleAvailable").value(available));
            mvc.perform(get("/api/products/" + code + "/surrender-examples"))
                    .andExpect(status().is(available ? 200 : 404));
        }
    }

    @Test
    void 시뮬레이션과_같은_시점의_환급률이_같다() throws Exception {
        mvc.perform(get("/api/simulator/estimate").param("joinType", "GENERAL").param("birthDate", "1986-10-01")
                        .param("sex", "M").param("payTermYears", "30").param("amount", "10000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points[4].standard.surrender.rate").value(82.1));
        mvc.perform(get("/api/products/4008400/surrender-examples"))
                .andExpect(jsonPath("$.points[4].elapsedYears").value(10))
                .andExpect(jsonPath("$.points[4].rate").value(82.1));
    }
}
