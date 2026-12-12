package kr.tave.minicore.wishlist;

// 찜 API 통합 테스트 (N8~N10).
// 추가·해제를 여러 번 불러도 결과가 같은지, 동시에 눌러도 1행인지, 남의 찜과 섞이지 않는지 확인한다.

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class WishlistApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    /** 판매 중인 상품 (버전이 2000년부터 유효) */
    private static final String ON_SALE = "T000021";
    /** 아직 판매 전 상품 (버전이 2999년부터) */
    private static final String NOT_ON_SALE = "T000022";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtProvider jwtProvider;

    private long me;

    @BeforeEach
    void setUp() {
        product(ON_SALE, "(테스트)찜 판매중", "2000-01-01");
        product(NOT_ON_SALE, "(테스트)찜 판매전", "2999-01-01");
        me = jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', '찜고객', DATE '1990-01-01', 'M', 'CUSTOMER') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local");
    }

    @Test
    void 찜을_두_번_추가해도_200이고_1행() throws Exception {
        mvc.perform(as(me, put("/api/me/wishlist/" + ON_SALE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productCode").value(ON_SALE))
                .andExpect(jsonPath("$.wishedAt").isNotEmpty())
                .andExpect(jsonPath("$.product.shortName").value("(테스트)찜 판매중"));
        mvc.perform(as(me, put("/api/me/wishlist/" + ON_SALE)))
                .andExpect(status().isOk());

        assertThat(count(me)).isEqualTo(1);
    }

    @Test
    void 동시에_여러_번_눌러도_1행() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(() -> mvc.perform(as(me, put("/api/me/wishlist/" + ON_SALE)))
                        .andReturn().getResponse().getStatus());
            }
            for (Future<Integer> f : pool.invokeAll(calls)) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdown();
        }
        assertThat(count(me)).isEqualTo(1);
    }

    @Test
    void 없는_상품코드는_404() throws Exception {
        mvc.perform(as(me, put("/api/me/wishlist/9999999")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    void 해제는_없어도_204() throws Exception {
        mvc.perform(as(me, put("/api/me/wishlist/" + ON_SALE))).andExpect(status().isOk());

        mvc.perform(as(me, delete("/api/me/wishlist/" + ON_SALE))).andExpect(status().isNoContent());
        mvc.perform(as(me, delete("/api/me/wishlist/" + ON_SALE))).andExpect(status().isNoContent());
        mvc.perform(as(me, delete("/api/me/wishlist/9999999"))).andExpect(status().isNoContent());
        assertThat(count(me)).isZero();
    }

    @Test
    void 목록은_내_찜만_페이지_형식으로_판매_전_상품은_카드_없이() throws Exception {
        long other = jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', '다른고객', DATE '1990-01-01', 'W', 'CUSTOMER') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local");
        mvc.perform(as(other, put("/api/me/wishlist/" + ON_SALE))).andExpect(status().isOk());
        mvc.perform(as(me, put("/api/me/wishlist/" + ON_SALE))).andExpect(status().isOk());
        mvc.perform(as(me, put("/api/me/wishlist/" + NOT_ON_SALE))).andExpect(status().isOk());

        mvc.perform(as(me, get("/api/me/wishlist")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.items[0].productCode").value(NOT_ON_SALE))
                .andExpect(jsonPath("$.items[0].product").doesNotExist())
                .andExpect(jsonPath("$.items[1].productCode").value(ON_SALE))
                .andExpect(jsonPath("$.items[1].product.productCode").value(ON_SALE));

        mvc.perform(as(me, get("/api/me/wishlist").param("size", "1")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void 로그인_없이는_401() throws Exception {
        mvc.perform(get("/api/me/wishlist")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/me/wishlist/" + ON_SALE)).andExpect(status().isUnauthorized());
    }

    private MockHttpServletRequestBuilder as(long userId, MockHttpServletRequestBuilder req) {
        String token = jwtProvider.issue(new LoginUser(userId, "u" + userId + "@test.local", Role.CUSTOMER));
        return req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private int count(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM wishlist WHERE user_id = ?", Integer.class, userId);
    }

    private void product(String code, String name, String effectiveFrom) {
        jdbc.update("""
                INSERT INTO product (product_code, short_name, terms_code) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """, code, name, "PT" + code.substring(2));
        jdbc.update("""
                INSERT INTO product_version (product_code, effective_from) VALUES (?, CAST(? AS DATE))
                ON CONFLICT DO NOTHING
                """, code, effectiveFrom);
    }
}
