package kr.tave.minicore.compare;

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
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 상품 비교(N3)를 실제 적재본 덤프(seed) 위에서 검증한다. 전부 비로그인 호출.
 * 업무 날짜 2026-11-27 고정 → 1986-10-01생 = 보험나이 40세 (상품요약서 예시 조건과 같은 나이).
 */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class CompareApiIntegrationTest {

    private static final String BUSINESS_DATE = "2026-11-27";
    private static final String AGE_40 = "1986-10-01";

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        ClockService fixedClockService() {
            return () -> LocalDate.parse(BUSINESS_DATE);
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

    private ResultActions compare(String codes, String birthDate, String amount, String payTermYears) throws Exception {
        return mvc.perform(get("/api/products/compare")
                .param("codes", codes).param("birthDate", birthDate).param("sex", "M")
                .param("amount", amount).param("payTermYears", payTermYears));
    }

    @Test
    void 두_상품을_요청한_순서대로_같은_조건으로_계산한다() throws Exception {
        compare("4008400,4008300", AGE_40, "10000000", "30")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.condition.insuranceAge").value(40))
                .andExpect(jsonPath("$.condition.payTermYears").value(30))
                .andExpect(jsonPath("$.columns", hasSize(2)))
                .andExpect(jsonPath("$.columns[*].productCode", contains("4008400", "4008300")))
                .andExpect(jsonPath("$.columns[0].available").value(true))
                .andExpect(jsonPath("$.columns[0].unavailableReason").value(nullValue()))
                // 상품요약서 예시표에서 역산한 월 보험료와 같다 (시뮬레이터 테스트와 같은 기준값)
                .andExpect(jsonPath("$.columns[0].monthlyPremium").value(18_190))
                .andExpect(jsonPath("$.columns[1].monthlyPremium").value(16_580))
                .andExpect(jsonPath("$.columns[0].surrenderType").value("STANDARD"))
                .andExpect(jsonPath("$.columns[1].surrenderType").value("HALF"));
    }

    @Test
    void 세_상품_비교에서_종신의_고정_정보를_채운다() throws Exception {
        compare("4008600,4008400,4008300", AGE_40, "10000000", "30")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns", hasSize(3)))
                .andExpect(jsonPath("$.columns[0].productName").value("(무)하나로표준2종종신"))
                .andExpect(jsonPath("$.columns[0].joinType").value("SIMPLIFIED"))
                .andExpect(jsonPath("$.columns[1].joinType").value("GENERAL"))
                .andExpect(jsonPath("$.columns[0].insureTerm.type").value("WHOLE_LIFE"))
                .andExpect(jsonPath("$.columns[0].insureTerm.toAge").value(nullValue()))
                .andExpect(jsonPath("$.columns[0].payTermOptions", contains(10, 15, 20, 30)))
                .andExpect(jsonPath("$.columns[0].coverages", contains("사망보험금")))
                .andExpect(jsonPath("$.columns[0].premiumWaiver", containsString("50% 이상")))
                .andExpect(jsonPath("$.columns[0].simulationSupported").value(true))
                .andExpect(jsonPath("$.columns[0].subscribable").value(true));
    }

    @Test
    void 환급률은_예시_조건과_같으면_EXACT_금액이_다르면_REFERENCE_30년납이_아니면_없음() throws Exception {
        compare("4008400,4008300", AGE_40, "10000000", "30")
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.basis").value("EXAMPLE_EXACT"))
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.rate").value(82.1))
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.exampleCondition.payTermYears").value(30))
                .andExpect(jsonPath("$.columns[1].surrenderRateAt10y.rate").value(45.0));
        compare("4008400,4008300", AGE_40, "20000000", "30")
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.basis").value("REFERENCE_RATE"))
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.rate").value(82.1));
        compare("4008400,4008300", AGE_40, "10000000", "20")
                .andExpect(jsonPath("$.columns[0].available").value(true))
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.basis").value("NOT_AVAILABLE"))
                .andExpect(jsonPath("$.columns[0].surrenderRateAt10y.rate").value(nullValue()));
    }

    @Test
    void 당뇨안심은_80세_만기로_계산되고_가입과_시뮬레이션은_안_된다() throws Exception {
        compare("4008400,4007200", AGE_40, "10000000", "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[1].available").value(true))
                .andExpect(jsonPath("$.columns[1].monthlyPremium").value(18_100))
                .andExpect(jsonPath("$.columns[1].insureTerm.type").value("TO_AGE"))
                .andExpect(jsonPath("$.columns[1].insureTerm.toAge").value(80))
                .andExpect(jsonPath("$.columns[1].joinType").value(nullValue()))
                .andExpect(jsonPath("$.columns[1].coverages[0]").value("사망보험금"))
                .andExpect(jsonPath("$.columns[1].coverages", hasSize(6)))
                .andExpect(jsonPath("$.columns[1].surrenderRateAt10y.rate").value(63.4))
                .andExpect(jsonPath("$.columns[1].simulationSupported").value(false))
                .andExpect(jsonPath("$.columns[1].subscribable").value(false));
    }

    @Test
    void 당뇨안심은_나이가_다르면_보험기간도_달라서_환급률을_주지_않는다() throws Exception {
        compare("4008400,4007200", "1976-10-01", "10000000", "20")
                .andExpect(jsonPath("$.condition.insuranceAge").value(50))
                .andExpect(jsonPath("$.columns[1].available").value(true))
                .andExpect(jsonPath("$.columns[1].surrenderRateAt10y.basis").value("NOT_AVAILABLE"));
    }

    @Test
    void 한_상품만_금액_한도를_넘으면_그_열만_available_false() throws Exception {
        // 당뇨안심 한도 2,000만 원. 다른 열은 정상 계산되고 응답은 200이다 (예외를 잡은 뒤 500이 나지 않는지도 확인)
        compare("4008400,4007200", AGE_40, "30000000", "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0].available").value(true))
                .andExpect(jsonPath("$.columns[1].available").value(false))
                .andExpect(jsonPath("$.columns[1].unavailableReason").value("AMOUNT_OUT_OF_RANGE"))
                .andExpect(jsonPath("$.columns[1].monthlyPremium").value(nullValue()))
                .andExpect(jsonPath("$.columns[1].coverages", hasSize(6)));
    }

    @Test
    void 가입_단위가_안_맞는_상품은_AMOUNT_NOT_UNIT_MULTIPLE() throws Exception {
        // 하나로OK는 지금 1,000만 원 단위, 당뇨안심은 500만 원 단위
        compare("4008400,4007200", AGE_40, "5000000", "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0].unavailableReason").value("AMOUNT_NOT_UNIT_MULTIPLE"))
                .andExpect(jsonPath("$.columns[1].available").value(true));
    }

    @Test
    void 나이는_되지만_납입기간이_안_되면_고를_수_있는_납입기간을_함께_준다() throws Exception {
        // 1종 30년납은 50세까지, 20년납은 60세까지
        compare("4008400,4008300", "1971-10-01", "10000000", "30")
                .andExpect(jsonPath("$.condition.insuranceAge").value(55))
                .andExpect(jsonPath("$.columns[0].unavailableReason").value("PAY_TERM_NOT_AVAILABLE"))
                .andExpect(jsonPath("$.columns[0].payTermOptions", contains(10, 15, 20)));
    }

    @Test
    void 가입_나이_밖이면_AGE_NOT_ALLOWED() throws Exception {
        compare("4008400,4007200", "1951-10-01", "10000000", "10")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.condition.insuranceAge").value(75))
                .andExpect(jsonPath("$.columns[0].unavailableReason").value("AGE_NOT_ALLOWED"))
                .andExpect(jsonPath("$.columns[0].payTermOptions", empty()))
                .andExpect(jsonPath("$.columns[1].unavailableReason").value("AGE_NOT_ALLOWED"));
    }

    @Test
    void 만기형_하나로OK는_비교_미지원으로_표시한다() throws Exception {
        compare("4008400,4008800", AGE_40, "10000000", "20")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[1].available").value(false))
                .andExpect(jsonPath("$.columns[1].unavailableReason").value("COMPARE_NOT_SUPPORTED"));
    }

    @Test
    void 상품_개수가_2개보다_적거나_3개보다_많으면_400() throws Exception {
        for (String codes : new String[] {"", "4008400", "4008300,4008400,4008500,4008600"}) {
            compare(codes, AGE_40, "10000000", "20")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("COMPARE_COUNT_INVALID"));
        }
    }

    @Test
    void 잘못된_입력은_열이_아니라_요청_전체를_거절한다() throws Exception {
        compare("4008400,4008400", AGE_40, "10000000", "20")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        compare("4008400,9999999", AGE_40, "10000000", "20")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        compare("4008400,4008300", AGE_40, "10000000", "40")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PAY_TERM_NOT_SUPPORTED"));
        compare("4008400,4008300", "2027-01-01", "10000000", "20")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BIRTH_DATE_IN_FUTURE"));
    }
}
