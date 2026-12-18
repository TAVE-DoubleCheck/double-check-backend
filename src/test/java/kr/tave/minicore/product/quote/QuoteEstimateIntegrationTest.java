package kr.tave.minicore.product.quote;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.domain.Sex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 계산 전용 진입점(estimate) — 비교(N3) · 추천 계산(N4)에서 가입 대상이 아닌 상품(당뇨안심)도 보험료를 구한다.
 * 실제 적재본(seed) + 사업방법서 가입금액 한도(reference_seed와 같은 값) 위에서 검증.
 * 업무 날짜 2026-10-26 고정 → 1986-10-26생 = 보험나이 40세.
 * 당뇨안심 보험기간 코드는 "가입 후 N년": 80세 만기 = 80 − 보험나이.
 */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@Testcontainers
class QuoteEstimateIntegrationTest {

    private static final String DIABETES = "4007200";
    private static final LocalDate AGE_40 = LocalDate.parse("1986-10-26");
    private static final LocalDate AGE_61 = LocalDate.parse("1965-10-26");
    private static final LocalDate AGE_66 = LocalDate.parse("1960-10-26");

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        ClockService fixedClockService() {
            return () -> LocalDate.parse("2026-10-26");
        }
    }

    @Autowired
    QuoteService quotes;

    @Autowired
    JdbcTemplate jdbc;

    private static boolean seeded = false;

    @BeforeEach
    void loadSeed() throws Exception {
        if (seeded) {
            return;
        }
        postgres.copyFileToContainer(
                MountableFile.forHostPath(Path.of("seed/product_seed.sql")), "/tmp/product_seed.sql");
        var result = postgres.execInContainer(
                "psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-f", "/tmp/product_seed.sql");
        assertThat(result.getExitCode()).as("seed 복원 실패: %s", result.getStderr()).isZero();
        // seed/reference_seed.sql의 sum_insured_limit 두 행과 같은 값 (사업방법서 P400072 3.가)
        jdbc.update("""
                INSERT INTO sum_insured_limit
                    (product_code, age_from, age_to, min_won, max_won, unit_won, source_doc, source_section)
                VALUES ('4007200', 15, 60, 5000000, 20000000, 5000000, 'saup_P400072_2504', '3.가'),
                       ('4007200', 61, 65, 5000000, 10000000, 5000000, 'saup_P400072_2504', '3.가')
                """);
        seeded = true;
    }

    @Test
    void 당뇨안심_남40_80세만기_20년납_500만원은_요율의_절반_9050원() {
        QuoteResult r = quotes.estimate(DIABETES, AGE_40, Sex.M, 20, "40", 5_000_000L);
        assertThat(r.insuranceAge()).isEqualTo(40);
        assertThat(r.premiumWonPerUnit()).isEqualTo(18_100L);   // 1,000만 원 기준 (상품요약서 p.28과 같은 값)
        assertThat(r.monthlyPremium()).isEqualTo(9_050L);
    }

    @Test
    void 당뇨안심_1000만원은_요율_그대로_여자는_여자_요율() {
        assertThat(quotes.estimate(DIABETES, AGE_40, Sex.M, 20, "40", 10_000_000L).monthlyPremium())
                .isEqualTo(18_100L);
        assertThat(quotes.estimate(DIABETES, AGE_40, Sex.W, 20, "40", 5_000_000L).monthlyPremium())
                .isEqualTo(5_750L);
    }

    @Test
    void 당뇨안심은_계산은_되지만_가입용_quote는_409() {
        assertThatThrownBy(() -> quotes.quote(DIABETES, AGE_40, Sex.M, 20, "40", 5_000_000L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.PRODUCT_NOT_SUBSCRIBABLE));
    }

    @Test
    void 당뇨안심_가입금액은_500만원_단위() {
        assertThatThrownBy(() -> quotes.estimate(DIABETES, AGE_40, Sex.M, 20, "40", 7_000_000L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_NOT_UNIT_MULTIPLE));
    }

    @Test
    void 당뇨안심_60세_이하_상한_2000만원_61세_이상_상한_1000만원() {
        assertThat(quotes.estimate(DIABETES, AGE_40, Sex.M, 20, "40", 20_000_000L).monthlyPremium())
                .isEqualTo(36_200L);
        assertThatThrownBy(() -> quotes.estimate(DIABETES, AGE_40, Sex.M, 20, "40", 25_000_000L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OUT_OF_RANGE));

        assertThat(quotes.estimate(DIABETES, AGE_61, Sex.M, 15, "19", 10_000_000L).monthlyPremium())
                .isEqualTo(25_400L);
        assertThatThrownBy(() -> quotes.estimate(DIABETES, AGE_61, Sex.M, 15, "19", 15_000_000L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OUT_OF_RANGE));
    }

    @Test
    void 당뇨안심_66세는_한도_구간_밖이라_RATE_NOT_FOUND() {
        assertThatThrownBy(() -> quotes.estimate(DIABETES, AGE_66, Sex.M, 10, "14", 5_000_000L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.RATE_NOT_FOUND));
    }

    @Test
    void 하나로OK는_estimate와_quote_결과가_같다_공통_한도_규칙_유지() {
        QuoteResult viaQuote = quotes.quote("4008400", AGE_40, Sex.M, 20, "99", 10_000_000L);
        QuoteResult viaEstimate = quotes.estimate("4008400", AGE_40, Sex.M, 20, "99", 10_000_000L);
        assertThat(viaEstimate).isEqualTo(viaQuote);

        // 한도 행이 없는 상품은 기존 공통 규칙(1,000만 원 배수) 그대로 → 500만 원은 거절
        assertThatThrownBy(() -> quotes.estimate("4008400", AGE_40, Sex.M, 20, "99", 5_000_000L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_NOT_UNIT_MULTIPLE));
    }
}
