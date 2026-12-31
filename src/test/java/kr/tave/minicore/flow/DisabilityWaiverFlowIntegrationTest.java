package kr.tave.minicore.flow;

// 새 파일 (#80): 장해 → 납입면제 전체 흐름 통합 테스트. 실제 API 만 순서대로 호출한다 (서비스·시계·장부 모킹 없음).
//   가입·첫 납부·자동이체 → 다음 납입일 자동 납부 → 고객 장해 청구 → 서류 업로드 → 확인 체크 → 심사·판정 60 → 승인
//   → 계약 PREMIUM_WAIVED → 이후 납입일을 여러 번 지나도 청구서·자동이체 입금 없음 → 장부 검사 불일치 0건.
//   승인자(나직원)는 판정 직원(관리자)과 다르게, 필수 서류는 모두 확인 → 승인 규칙을 보완해도 그대로 동작.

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
        "auth.admin.email=waiver-flow-admin@test.local", "auth.admin.password=waiver-flow-admin-password-1234"
})
@AutoConfigureMockMvc
@Testcontainers
class DisabilityWaiverFlowIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final long AMOUNT = 10_000_000L; // 가입금액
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
    void 장해_승인_후_납입면제되면_청구서와_입금이_멈춘다() throws Exception {
        restoreProductSeed();
        String staff = login("waiver-flow-admin@test.local", "waiver-flow-admin-password-1234", "ADMIN");
        String approver = createStaffAndLogin("waiver-flow-approver@test.local", "나직원");
        LocalDate initial = LocalDate.parse(call(get("/api/admin/clock"), staff, 200).required("businessDate").asText());
        LocalDate base = LocalDate.of(Math.max(initial.getYear(), 2026) + 1, 2, 15);
        jdbc.update("UPDATE system_clock SET business_date=? WHERE id=1", base); // 계약이 없는 준비 단계에서만 직접 설정

        // 1. 가입·첫 납부 → 자동이체 켜기 → 다음 납입일(3/15) 자동 납부 = 입금 2줄
        Joined joined = joinAndPayFirst(base, "장해고객", "waiver-customer@test.local");
        long contract = joined.contractId();
        call(patch("/api/contracts/{id}/auto-debit", contract).content(body(Map.of("enabled", true))), joined.token(), 200);
        LocalDate today = LocalDate.of(base.getYear(), 3, 20);
        advance(base, today, staff);
        Map<String, Object> beforeClaim = snapshot(contract);
        assertThat(beforeClaim.get("premium_in_count")).isEqualTo(2L);
        long paidPremium = 2 * joined.premium();

        // 2. 고객 장해 청구 (사고 3/18)
        JsonNode claim = call(post("/api/claims").content(body(Map.of(
                "contractId", contract, "type", "DISABILITY", "accidentDate", today.minusDays(2),
                "accidentDescription", "작업 중 손목 절단"))), joined.token(), 201);
        long claimId = claim.required("claimId").asLong();
        assertThat(claim.required("intakeChannel").asText()).isEqualTo("CUSTOMER");

        // 3. 고객 서류 업로드 3종 → 직원 확인 체크
        List<Long> docIds = new ArrayList<>();
        for (String type : List.of("CLAIM_FORM", "DIAGNOSIS", "ID_CARD")) {
            docIds.add(upload("/api/claims/" + claimId + "/documents", type, joined.token(), 201)
                    .required("documentId").asLong());
        }
        for (long docId : docIds) {
            call(patch("/api/admin/claims/{c}/documents/{d}", claimId, docId)
                    .content(body(Map.of("verified", true))), staff, 200);
        }
        JsonNode myDocs = call(get("/api/claims/{id}/documents", claimId), joined.token(), 200);
        assertThat(myDocs.size()).isEqualTo(3);
        for (JsonNode d : myDocs) {
            assertThat(d.required("verified").asBoolean()).isTrue();
        }

        // 4. 심사 시작·판정 60 (관리자) → 승인 (다른 직원) → 청구 CLOSED, 계약 납입면제
        call(post("/api/admin/claims/{id}/review", claimId), staff, 200);
        call(post("/api/admin/claims/{id}/assessments", claimId).content(body(Map.of(
                "disabilityRate", 60, "basis", "별표3 8.팔의 장해", "reason", "진단서 기준"))), staff, 201);
        JsonNode approved = call(post("/api/admin/claims/{id}/approve", claimId), approver, 200);
        assertThat(approved.required("status").asText()).isEqualTo("CLOSED");
        assertThat(approved.required("contractStatus").asText()).isEqualTo("PREMIUM_WAIVED");
        assertThat(approved.required("decidedOn").asText()).isEqualTo(today.toString());
        assertThat(call(get("/api/contracts/{id}", contract), joined.token(), 200).required("status").asText())
                .isEqualTo("PREMIUM_WAIVED");
        Map<String, Object> afterApproval = snapshot(contract);
        assertThat(afterApproval.get("premium_in_total")).isEqualTo(paidPremium); // 승인은 돈이 오가지 않음
        assertThat(afterApproval.get("claim_out_count")).isEqualTo(0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payout WHERE claim_id=?", Long.class, claimId)).isZero();
        assertBalanced(staff, paidPremium, 0, today);

        // 5. 4/15·5/15·6/15·7/15 납입일을 지나도 새 청구서·자동이체 입금·실효 없음
        LocalDate later = LocalDate.of(base.getYear(), 7, 16);
        advance(today, later, staff);
        Map<String, Object> afterMonths = snapshot(contract);
        assertThat(afterMonths.get("bill_count")).isEqualTo(afterApproval.get("bill_count"));
        assertThat(afterMonths.get("premium_in_total")).isEqualTo(paidPremium);
        assertThat(call(get("/api/contracts/{id}", contract), joined.token(), 200).required("status").asText())
                .isEqualTo("PREMIUM_WAIVED");
        assertBalanced(staff, paidPremium, 0, later);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_work_run WHERE status='FAILED'", Long.class)).isZero();

        // 6. 고객 청구 목록에는 처리 완료(CLOSED)
        assertThat(call(get("/api/claims"), joined.token(), 200).required("items").get(0).required("status").asText())
                .isEqualTo("CLOSED");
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
