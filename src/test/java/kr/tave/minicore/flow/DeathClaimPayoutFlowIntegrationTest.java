package kr.tave.minicore.flow;

// 새 파일 (#80): 사망보험금 전체 흐름 통합 테스트. 실제 API 만 순서대로 호출한다 (서비스·시계·장부 모킹 없음).
//   가입·첫 납부 → 직원 사망 대리 접수 → 서류 대리 업로드 → 확인 체크 → 심사 → 승인 → 지급
//   → 장부 출금 1줄·계약 종료·재지급 409 → 이후 납입일이 지나도 청구서·입금 없음 → 장부 검사 불일치 0건.
//   승인자(나직원)는 접수·심사 직원(관리자)과 다르게, 필수 서류는 모두 확인 → 승인 규칙을 보완해도 그대로 동작.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ingest.run-on-startup=false", "ingest.service-key=test-key",
        "auth.admin.email=death-flow-admin@test.local", "auth.admin.password=death-flow-admin-password-1234"
})
@AutoConfigureMockMvc
@Testcontainers
class DeathClaimPayoutFlowIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final long AMOUNT = 10_000_000L; // 가입금액 = 사망보험금 (단순화)
    private static final byte[] PDF = "%PDF-1.4 flow".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void 사망_접수부터_지급까지_장부와_계약이_맞는다() throws Exception {
        restoreProductSeed();
        String staff = login("death-flow-admin@test.local", "death-flow-admin-password-1234", "ADMIN");
        String approver = createStaffAndLogin("death-flow-approver@test.local", "나직원");
        LocalDate initial = LocalDate.parse(call(get("/api/admin/clock"), staff, 200).required("businessDate").asText());
        LocalDate base = LocalDate.of(Math.max(initial.getYear(), 2026) + 1, 2, 15);
        jdbc.update("UPDATE system_clock SET business_date=? WHERE id=1", base); // 계약이 없는 준비 단계에서만 직접 설정

        // 1. 가입·첫 납부 → ACTIVE, 장부 입금 1줄
        Joined joined = joinAndPayFirst(base, "사망고객", "death-customer@test.local");
        long contract = joined.contractId();

        // 2. 5일 뒤 유족 연락 → 직원 사망 대리 접수 (사망일 = 3일 전)
        LocalDate today = base.plusDays(5);
        advance(base, today, staff);
        LocalDate deathDate = today.minusDays(2);
        JsonNode claim = call(post("/api/admin/claims").content(body(Map.of(
                "contractId", contract, "deathDate", deathDate,
                "claimantName", "수익자", "claimantRelation", "SPOUSE"))), staff, 201);
        long claimId = claim.required("claimId").asLong();
        assertThat(claim.required("status").asText()).isEqualTo("RECEIVED");
        assertThat(claim.required("intakeChannel").asText()).isEqualTo("STAFF");

        // 3. 유족 서류 대리 업로드 3종 → 확인 체크
        List<Long> docIds = new ArrayList<>();
        for (String type : List.of("CLAIM_FORM", "DEATH_CERTIFICATE", "ID_CARD")) {
            JsonNode doc = upload("/api/admin/claims/" + claimId + "/documents", type, staff, 201);
            docIds.add(doc.required("documentId").asLong());
        }
        for (long docId : docIds) {
            JsonNode verified = call(patch("/api/admin/claims/{c}/documents/{d}", claimId, docId)
                    .content(body(Map.of("verified", true))), staff, 200);
            assertThat(verified.required("verified").asBoolean()).isTrue();
        }

        // 4. 심사 시작(관리자) → 상세 점검 모두 통과 → 승인(다른 직원)
        call(post("/api/admin/claims/{id}/review", claimId), staff, 200);
        JsonNode detail = call(get("/api/admin/claims/{id}", claimId), approver, 200);
        assertThat(detail.required("contract").required("statusOnAccidentDate").asText()).isEqualTo("ACTIVE");
        for (JsonNode check : detail.required("checks")) {
            assertThat(check.required("passed").asBoolean()).as(check.required("check").asText()).isTrue();
        }
        JsonNode approved = call(post("/api/admin/claims/{id}/approve", claimId), approver, 200);
        assertThat(approved.required("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.required("payoutAmount").asLong()).isEqualTo(AMOUNT);
        long payoutId = approved.required("payoutId").asLong();

        // 5. 지급 실행 → 지급건·청구 PAID, 장부 출금, 계약 TERMINATED
        Map<String, Object> beforePayout = snapshot(contract);
        JsonNode paid = call(post("/api/admin/payouts/{id}/execute", payoutId), approver, 200);
        assertThat(paid.required("amount").asLong()).isEqualTo(AMOUNT);
        assertThat(paid.required("paidOn").asText()).isEqualTo(today.toString());
        assertThat(paid.required("contractStatus").asText()).isEqualTo("TERMINATED");
        assertThat(call(get("/api/contracts/{id}", contract), joined.token(), 200).required("status").asText())
                .isEqualTo("TERMINATED");
        Map<String, Object> afterPayout = snapshot(contract);
        assertThat(afterPayout.get("claim_out_count")).isEqualTo(1L);
        assertThat(afterPayout.get("claim_out_total")).isEqualTo(AMOUNT);
        assertThat(afterPayout.get("premium_in_total")).isEqualTo(beforePayout.get("premium_in_total")); // 입금은 그대로
        assertBalanced(staff, joined.premium(), AMOUNT, today);

        // 6. 같은 지급건 재실행 → 409, 장부·계약 변화 없음 (돈은 한 번만)
        assertThat(call(post("/api/admin/payouts/{id}/execute", payoutId), approver, 409).required("code").asText())
                .isEqualTo("PAYOUT_ALREADY_PAID");
        assertThat(snapshot(contract)).isEqualTo(afterPayout);

        // 7. 고객 청구 목록 PAID, 직원 지급 목록 PAID
        JsonNode myClaims = call(get("/api/claims"), joined.token(), 200);
        assertThat(myClaims.required("items").get(0).required("status").asText()).isEqualTo("PAID");
        JsonNode payouts = call(get("/api/admin/payouts").param("status", "PAID"), staff, 200);
        assertThat(payouts.required("items").get(0).required("payoutId").asLong()).isEqualTo(payoutId);

        // 8. 다음 납입일을 지나도 종료 계약에는 청구서·입금·추가 출금이 생기지 않는다
        LocalDate later = LocalDate.of(base.getYear(), 4, 16);
        advance(today, later, staff);
        assertThat(snapshot(contract)).isEqualTo(afterPayout);
        assertBalanced(staff, joined.premium(), AMOUNT, later);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE status='FAILED'", Long.class)).isZero();
    }

    // ── 도우미 ──

    /** 가입 결과: 계약 id, 고객 토큰, 월 보험료 */
    private record Joined(long contractId, String token, long premium) {
    }

    /** 회원가입·로그인 → 보험료 조회 → 가입(수익자 = 수익자/배우자) → 첫 보험료 납부 → ACTIVE */
    private Joined joinAndPayFirst(LocalDate base, String name, String email) throws Exception {
        LocalDate birth = base.minusYears(30); // 기존 흐름 테스트와 같은 나이 (요율표 범위 안)
        String password = "flow-customer-password-1234";
        call(post("/api/auth/signup").content(body(Map.of("email", email, "password", password,
                "name", name, "birthDate", birth, "sex", "M"))), null, 201);
        String token = login(email, password, "CUSTOMER");
        JsonNode quote = call(get("/api/products/4008400/quote").param("birthDate", birth.toString()).param("sex", "M")
                .param("payTermYears", "10").param("amount", String.valueOf(AMOUNT)).param("insureTermCode", "99"), null, 200);
        long premium = quote.required("monthlyPremium").asLong();
        JsonNode applied = call(post("/api/contracts").content(body(Map.of(
                "productCode", "4008400", "amount", AMOUNT, "insureTermCode", "99", "payTermYears", 10,
                "beneficiaryName", "수익자", "beneficiaryRelation", "SPOUSE",
                "expectedVersionId", quote.required("versionId").asLong(), "expectedMonthlyPremium", premium))), token, 201);
        long contract = applied.required("contractId").asLong();
        long firstBill = applied.required("firstBill").required("billId").asLong();
        assertThat(call(post("/api/bills/{id}/pay", firstBill), token, 200).required("contractStatus").asText())
                .isEqualTo("ACTIVE");
        return new Joined(contract, token, premium);
    }

    private void restoreProductSeed() throws Exception {
        postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("seed/product_seed.sql")), "/tmp/products.sql");
        var seed = postgres.execInContainer("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(),
                "-v", "ON_ERROR_STOP=1", "-f", "/tmp/products.sql");
        assertThat(seed.getExitCode()).as(seed.getStderr()).isZero();
    }

    /** 두 번째 직원 계정 (승인자). 직원 가입 API 가 없어 DB 에 넣고, 로그인은 실제 API 로 */
    private String createStaffAndLogin(String email, String name) throws Exception {
        String password = "flow-staff-password-1234";
        jdbc.update("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, ?, ?, DATE '1985-01-01', 'W', 'ADMIN')
                """, email, passwordEncoder.encode(password), name);
        return login(email, password, "ADMIN");
    }

    private JsonNode advance(LocalDate from, LocalDate to, String staff) throws Exception {
        JsonNode result = call(post("/api/admin/clock/advance").content(body(Map.of(
                "from", from, "days", ChronoUnit.DAYS.between(from, to)))), staff, 200);
        assertThat(result.required("to").asText()).isEqualTo(to.toString());
        return result;
    }

    /** 장부 검사: 불일치 0건, 입금 합 = 낸 보험료 합, 출금 합 = 지급액 */
    private void assertBalanced(String staff, long premium, long claimOut, LocalDate date) throws Exception {
        JsonNode result = call(post("/api/admin/reconciliation/run"), staff, 200);
        assertThat(result.required("throughDate").asText()).isEqualTo(date.toString());
        assertThat(result.required("status").asText()).isEqualTo("BALANCED");
        assertThat(result.required("mismatchCount").asInt()).isZero();
        assertThat(result.required("premiumInTotal").asLong()).isEqualTo(premium);
        assertThat(result.required("claimOutTotal").asLong()).isEqualTo(claimOut);
        for (JsonNode check : result.required("checks")) {
            assertThat(check.required("passed").asBoolean()).isTrue();
        }
    }

    /** 이 계약의 돈·상태 기록 묶음 (전후 비교용) */
    private Map<String, Object> snapshot(long contract) {
        return jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM premium_bill WHERE contract_id=?) AS bill_count,
                       (SELECT count(*) FROM ledger WHERE contract_id=? AND type='PREMIUM_IN') AS premium_in_count,
                       (SELECT coalesce(sum(amount),0)::bigint FROM ledger WHERE contract_id=? AND type='PREMIUM_IN') AS premium_in_total,
                       (SELECT count(*) FROM ledger WHERE contract_id=? AND type='CLAIM_OUT') AS claim_out_count,
                       (SELECT coalesce(sum(amount),0)::bigint FROM ledger WHERE contract_id=? AND type='CLAIM_OUT') AS claim_out_total,
                       (SELECT count(*) FROM contract_history WHERE contract_id=?) AS history_count
                """, contract, contract, contract, contract, contract, contract);
    }

    private JsonNode upload(String url, String docType, String token, int expected) throws Exception {
        String body = mvc.perform(multipart(url)
                        .file(new MockMultipartFile("file", docType.toLowerCase() + ".pdf", MediaType.APPLICATION_PDF_VALUE, PDF))
                        .param("docType", docType)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private String login(String email, String password, String role) throws Exception {
        JsonNode result = call(post("/api/auth/login").content(body(Map.of("email", email, "password", password))), null, 200);
        assertThat(result.required("user").required("role").asText()).isEqualTo(role);
        return result.required("accessToken").asText();
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token, int expected) throws Exception {
        request.contentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    private String body(Object value) throws Exception {
        return json.writeValueAsString(value);
    }
}
