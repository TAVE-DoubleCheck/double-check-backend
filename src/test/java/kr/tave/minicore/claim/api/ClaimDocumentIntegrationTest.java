package kr.tave.minicore.claim.api;

// 새 파일 (#72): 청구 서류 API 통합 테스트 (Testcontainers PostgreSQL + 실제 보안 설정).
//   API 4 내 청구 서류 목록, 13 서류 PDF 열람, 14 서류 확인 체크.
//   업로드 API(3·12)는 다음 이슈라 서류는 SQL로 직접 넣는다.
// 추가 (#75): 업로드 API 3 고객, 12 직원 대리 — 교체·확인함 해제, PDF 검사, 권한·상태, 파일 이름 정리.

import com.jayway.jsonpath.JsonPath;
import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.security.JwtProvider;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.claim.domain.ClaimantRelation;
import kr.tave.minicore.claim.domain.RejectReason;
import kr.tave.minicore.claim.service.ClaimIntakeService;
import kr.tave.minicore.claim.service.ClaimReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class ClaimDocumentIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final LocalDate ACCIDENT = LocalDate.of(2026, 5, 20);
    private static final byte[] PDF = "%PDF-1.4 test".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtProvider jwt;

    @Autowired
    ClaimIntakeService intake;

    @Autowired
    ClaimReviewService review;

    private LoginUser customer;
    private LoginUser staff;
    private long claimId;
    private long contractId;

    /** 테스트마다 고객·직원, 유지 중 계약 1건, 장해 청구 1건 */
    @BeforeEach
    void setUp() {
        jdbc.update("UPDATE system_clock SET business_date = DATE '2026-07-01' WHERE business_date < DATE '2026-07-01'");
        customer = new LoginUser(insertUser("CUSTOMER", "서류고객"), "c@test.local", Role.CUSTOMER);
        staff = new LoginUser(insertUser("ADMIN", "서류직원"), "s@test.local", Role.ADMIN);
        contractId = insertContract(customer.id());
        claimId = intake.receiveDisability(customer, contractId, ACCIDENT, "작업 중 손목 절단").getId();
    }

    // ── API 4 내 청구 서류 목록 ──

    /** 내 청구 서류는 종류 순으로 나오고 직원 id는 빠진다. 남의 청구·없는 청구는 같은 404 */
    @Test
    void 내_서류_목록은_내_청구만_남의_청구는_404() throws Exception {
        insertDocument(claimId, "DIAGNOSIS", "진단서.pdf");
        insertDocument(claimId, "CLAIM_FORM", "청구서.pdf");

        get("/api/claims/" + claimId + "/documents", customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].docType", contains("CLAIM_FORM", "DIAGNOSIS")))
                .andExpect(jsonPath("$[0].verified").value(false))
                .andExpect(jsonPath("$[0].verifiedBy").doesNotExist()) // 고객 응답에 직원 계정 없음
                .andExpect(jsonPath("$[0].uploadedBy").doesNotExist());

        LoginUser other = new LoginUser(insertUser("CUSTOMER", "남고객"), "o@test.local", Role.CUSTOMER);
        get("/api/claims/" + claimId + "/documents", other)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CLAIM_NOT_FOUND")); // 403이 아니라 404: 존재 여부를 숨김
        get("/api/claims/999999/documents", customer).andExpect(status().isNotFound());
    }

    // ── API 13 서류 PDF 열람 ──

    /** PDF 원본 그대로 + 바로 열기(inline)·한글 파일 이름·nosniff·캐시 금지 헤더 */
    @Test
    void PDF_열람_원본과_보안_헤더() throws Exception {
        long docId = insertDocument(claimId, "DIAGNOSIS", "진단서.pdf");

        get("/api/admin/claims/" + claimId + "/documents/" + docId, staff)
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(PDF))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("filename*=UTF-8''")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));

        get("/api/admin/claims/" + claimId + "/documents/" + docId, customer).andExpect(status().isForbidden());
    }

    /** 다른 청구의 서류 id를 경로에 넣으면 404 DOCUMENT_NOT_FOUND (청구 id만 바꿔 남의 서류를 여는 것 방지) */
    @Test
    void 다른_청구의_서류는_404() throws Exception {
        long docId = insertDocument(claimId, "DIAGNOSIS", "진단서.pdf");
        long otherContract = insertContract(customer.id());
        long otherClaim = intake.receiveDisability(customer, otherContract, ACCIDENT, "다른 사고").getId();

        get("/api/admin/claims/" + otherClaim + "/documents/" + docId, staff)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DOCUMENT_NOT_FOUND"));
        get("/api/admin/claims/999999/documents/" + docId, staff)
                .andExpect(jsonPath("$.code").value("CLAIM_NOT_FOUND"));
    }

    // ── API 14 서류 확인 체크 ──

    /** 체크하면 확인한 직원·시각을 서버가 기록, 해제하면 둘 다 지움. verified 빠지면 400 */
    @Test
    void 확인_체크와_해제() throws Exception {
        long docId = insertDocument(claimId, "DIAGNOSIS", "진단서.pdf");
        String url = "/api/admin/claims/" + claimId + "/documents/" + docId;

        patch(url, "{\"verified\":true}", staff)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true))
                .andExpect(jsonPath("$.verifiedBy").value(staff.id()))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty());

        patch(url, "{\"verified\":false}", staff)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(false))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist());

        patch(url, "{}", staff)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    /** 거절로 결정된 청구는 서류 확인을 바꿀 수 없다 → 409 */
    @Test
    void 결정된_청구는_확인_체크_409() throws Exception {
        long docId = insertDocument(claimId, "DIAGNOSIS", "진단서.pdf");
        review.startReview(claimId, staff.id());
        review.reject(claimId, staff.id(), RejectReason.DISABILITY_RATE_UNDER_50, "테스트");

        patch("/api/admin/claims/" + claimId + "/documents/" + docId, "{\"verified\":true}", staff)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_CLAIM_STATUS"));
        Boolean verified = jdbc.queryForObject("SELECT is_verified FROM claim_document WHERE id = ?", Boolean.class, docId);
        assertThat(verified).isFalse(); // DB도 그대로
    }

    // ── API 3·12 업로드 ──

    /** 새로 올리면 201, 같은 종류를 다시 올리면 200 + 같은 행 교체 + 확인함 해제 */
    @Test
    void 업로드_201_같은_종류_재업로드는_교체_200_확인함_해제() throws Exception {
        String url = "/api/claims/" + claimId + "/documents";
        String body = upload(url, "DIAGNOSIS", "진단서.pdf", PDF, customer)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.docType").value("DIAGNOSIS"))
                .andExpect(jsonPath("$.fileName").value("진단서.pdf"))
                .andExpect(jsonPath("$.sizeBytes").value(PDF.length))
                .andExpect(jsonPath("$.verified").value(false))
                .andReturn().getResponse().getContentAsString();
        long docId = ((Number) JsonPath.read(body, "$.documentId")).longValue();

        patch("/api/admin/claims/" + claimId + "/documents/" + docId, "{\"verified\":true}", staff)
                .andExpect(status().isOk());

        byte[] newer = "%PDF-1.7 newer".getBytes(StandardCharsets.US_ASCII);
        upload(url, "DIAGNOSIS", "진단서_재발급.pdf", newer, customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(docId)) // 같은 행
                .andExpect(jsonPath("$.fileName").value("진단서_재발급.pdf"))
                .andExpect(jsonPath("$.verified").value(false)); // 새 파일은 다시 확인 필요

        assertThat(jdbc.queryForObject("SELECT count(*) FROM claim_document WHERE claim_id = ?", Long.class, claimId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT verified_by FROM claim_document WHERE id = ?", Long.class, docId)).isNull();
        get("/api/admin/claims/" + claimId + "/documents/" + docId, staff)
                .andExpect(content().bytes(newer));
    }

    /** 내용이 PDF가 아님(이름만 .pdf)·빈 파일·청구 종류에 맞지 않는 서류·docType 누락 → 400 */
    @Test
    void PDF_아님_빈_파일_맞지_않는_종류는_400() throws Exception {
        String url = "/api/claims/" + claimId + "/documents";
        upload(url, "DIAGNOSIS", "가짜.pdf", "<html>".getBytes(StandardCharsets.UTF_8), customer)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));
        upload(url, "DIAGNOSIS", "빈.pdf", new byte[0], customer)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));
        upload(url, "DEATH_CERTIFICATE", "사망진단서.pdf", PDF, customer) // 장해 청구에 사망진단서
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DOCUMENT_INVALID"));
        upload(url, "NOPE", "a.pdf", PDF, customer).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM claim_document WHERE claim_id = ?", Long.class, claimId))
                .isZero();
    }

    /** 남의 청구 → 404, 거절된 청구 → 409 */
    @Test
    void 남의_청구는_404_결정된_청구는_409() throws Exception {
        String url = "/api/claims/" + claimId + "/documents";
        LoginUser other = new LoginUser(insertUser("CUSTOMER", "남고객"), "o@test.local", Role.CUSTOMER);
        upload(url, "CLAIM_FORM", "a.pdf", PDF, other)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CLAIM_NOT_FOUND"));

        review.startReview(claimId, staff.id());
        review.reject(claimId, staff.id(), RejectReason.DISABILITY_RATE_UNDER_50, "테스트");
        upload(url, "CLAIM_FORM", "a.pdf", PDF, customer)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_CLAIM_STATUS"));
    }

    /** 직원 대리 업로드: 사망 청구에 사망진단서, 업로드한 사람 = 직원. 고객 토큰은 403 */
    @Test
    void 직원_대리_업로드_사망진단서() throws Exception {
        long deathClaim = intake.receiveDeath(staff, contractId, ACCIDENT, "이수익", ClaimantRelation.SPOUSE).getId();
        String url = "/api/admin/claims/" + deathClaim + "/documents";

        upload(url, "DEATH_CERTIFICATE", "사망진단서.pdf", PDF, staff)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.claimId").value(deathClaim))
                .andExpect(jsonPath("$.uploadedBy").value(staff.id()));
        upload(url, "DIAGNOSIS", "진단서.pdf", PDF, staff).andExpect(status().isBadRequest()); // 사망 청구에 장해진단서
        upload(url, "ID_CARD", "신분증.pdf", PDF, customer).andExpect(status().isForbidden());
    }

    /** 파일 이름의 경로 부분은 떼고 저장 (../../ 로 화면·헤더를 깨지 않게) */
    @Test
    void 파일_이름_경로_제거() throws Exception {
        upload("/api/claims/" + claimId + "/documents", "ID_CARD", "../../etc/신분증.pdf", PDF, customer)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("신분증.pdf"));
    }

    // ── 도우미 ──

    private ResultActions upload(String url, String docType, String fileName, byte[] bytes, LoginUser who)
            throws Exception {
        return mvc.perform(MockMvcRequestBuilders.multipart(url)
                .file(new MockMultipartFile("file", fileName, MediaType.APPLICATION_PDF_VALUE, bytes))
                .param("docType", docType)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who)));
    }

    private ResultActions get(String url, LoginUser who) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who)));
    }

    private ResultActions patch(String url, String body, LoginUser who) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.patch(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** 서류 정보 + PDF 내용 직접 넣기 (조회·열람·확인 테스트를 업로드와 따로 확인) */
    private long insertDocument(long claimId, String docType, String fileName) {
        long id = jdbc.queryForObject("""
                INSERT INTO claim_document (claim_id, doc_type, file_name, content_type, size_bytes, uploaded_by)
                VALUES (?, ?, ?, 'application/pdf', ?, ?) RETURNING id
                """, Long.class, claimId, docType, fileName, PDF.length, customer.id());
        jdbc.update("INSERT INTO claim_document_content (document_id, content) VALUES (?, ?)", id, PDF);
        return id;
    }

    private long insertContract(long userId) {
        long versionId = ensureProductVersion();
        long id = jdbc.queryForObject("""
                INSERT INTO contract (user_id, version_id, sex, insurance_age, insured_amount, monthly_premium,
                                      pay_term_plan_type, pay_term_plan_value, pay_term_years, insure_term_code,
                                      applied_on, contract_date, billing_day, status, beneficiary_name, beneficiary_relation)
                VALUES (?, ?, 'M', 40, 10000000, 18190, 'FIXED_YEARS', 30, 30, '99',
                        DATE '2026-03-10', DATE '2026-03-15', 15, 'ACTIVE', '이수익', 'SPOUSE')
                RETURNING id
                """, Long.class, userId, versionId);
        jdbc.update("""
                INSERT INTO contract_history (contract_id, from_status, to_status, reason, actor_type, actor_id, occurred_on)
                VALUES (?, NULL, 'PENDING', '테스트', 'BATCH', NULL, DATE '2026-03-10'),
                       (?, 'PENDING', 'ACTIVE', '테스트', 'BATCH', NULL, DATE '2026-03-15')
                """, id, id);
        return id;
    }

    private long ensureProductVersion() {
        jdbc.update("""
                INSERT INTO product (product_code, short_name, terms_code)
                VALUES ('T000072', '(테스트)청구서류', 'PT00072') ON CONFLICT DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO product_version (product_code, effective_from)
                VALUES ('T000072', DATE '2026-01-01') ON CONFLICT DO NOTHING
                """);
        return jdbc.queryForObject("SELECT id FROM product_version WHERE product_code = 'T000072'", Long.class);
    }

    private long insertUser(String role, String name) {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', ?, DATE '1996-03-01', 'M', ?) RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local", name, role);
    }
}
