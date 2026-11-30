package kr.tave.minicore.ingest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 적재 대상 상품명이 여러 개일 때 (API v0.5 C3).
 * 두 검색어가 같은 상품을 돌려줘도(예: '하나로'와 '하나로OK') 행이 두 번 쓰이거나
 * "같은 요율 키 중복" 검증에 걸리지 않아야 한다.
 */
@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key",
        "ingest.call-interval-ms=0",
        "ingest.premium.age-min=30",
        "ingest.premium.age-max=30",
        "ingest.product-queries[0]=하나로",
        "ingest.product-queries[1]=하나로OK"
})
@Testcontainers
class IngestServiceMultiQueryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @MockitoBean
    PublicApiClient client;

    @Autowired
    IngestService service;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void stubApi() {
        jdbc.execute("TRUNCATE coverage, premium_rate, product_version, product, raw_api_response, ingest_log RESTART IDENTITY CASCADE");
        jdbc.update("UPDATE system_clock SET business_date = DATE '2026-10-27' WHERE business_date < DATE '2026-10-27'");

        // 검색어와 상관없이 같은 응답 → 두 검색어 결과가 완전히 겹치는 상황
        when(client.get(anyString(), anyString(), anyMap())).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            Map<String, String> params = inv.getArgument(2);
            if (url.contains("TermsView")) {
                return Fixtures.read("terms_hanaro_real.json");
            }
            if (url.contains("FeeCalculation")) {
                return "M".equals(params.get("SEX_S1"))
                        ? Fixtures.read("premium_hanaro_30M_SYNTHETIC.json")
                        : Fixtures.EMPTY_RESPONSE;
            }
            if (url.contains("GuaranteeContent")) {
                return Fixtures.read("coverage_page1_real.json");
            }
            throw new IllegalArgumentException(url);
        });
    }

    @Test
    void 검색어_결과가_겹쳐도_행은_한_번만_쓴다() {
        service.run();

        // 검색어 1개일 때와 같은 행 수 (IngestServiceIntegrationTest 기준값)
        assertThat(count("product")).isEqualTo(8);
        assertThat(count("product_version")).isEqualTo(8);
        assertThat(count("premium_rate")).isEqualTo(16);
        assertThat(count("coverage")).isEqualTo(7);
        // 호출은 검색어마다 한다: (약관 1 + 보험료 2 + 보장 1) × 2
        assertThat(count("raw_api_response")).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT call_count FROM ingest_log WHERE api = 'PREMIUM'", Integer.class))
                .isEqualTo(4);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }
}
