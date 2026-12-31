package kr.tave.minicore.claim.api;

// 새 파일 (#70): 청구·지급 조회 API 통합 테스트 (Testcontainers PostgreSQL + 실제 보안 설정).
//   API 2 내 청구 목록, 5 직원 청구 목록, 6 청구 상세, 15 계약 찾기, 16 지급 목록.
//   같은 클래스의 테스트는 DB를 함께 쓰므로, 직원 목록은 "필터에 맞는 건만 나오는가 + 내가 만든 건이 있는가"로 확인한다.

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "ingest.run-on-startup=false",
        "ingest.service-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
class ClaimQueryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    private static final LocalDate ACCIDENT = LocalDate.of(2026, 5, 20);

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
    private String customerName; // 테스트마다 다른 이름 (이름 검색이 다른 테스트 데이터와 섞이지 않게)
    private long contractId;

    /** 테스트마다 고객·직원과 유지 중(ACTIVE) 계약 1건. 수익자 이수익(배우자) */
    @BeforeEach
    void setUp() {
        jdbc.update("UPDATE system_clock SET business_date = DATE '2026-07-01' WHERE business_date < DATE '2026-07-01'");
        customerName = "조회" + UUID.randomUUID().toString().substring(0, 6);
        customer = new LoginUser(insertUser("CUSTOMER", customerName), "c@test.local", Role.CUSTOMER);
        staff = new LoginUser(insertUser("ADMIN", "이직원"), "s@test.local", Role.ADMIN);
        contractId = insertContract(customer.id());
    }

    // ── API 2 내 청구 목록 ──

    /** 내 청구만 보이고, 거절이면 사유 코드는 주되 직원 메모는 주지 않는다. 남의 고객 목록에는 안 보인다 */
    @Test
    void 내_청구_목록은_내_것만_거절_사유_포함_메모_제외() throws Exception {
        long claimId = disabilityClaim();
        review.startReview(claimId, staff.id());
        review.reject(claimId, staff.id(), RejectReason.DISABILITY_RATE_UNDER_50, "내부 메모: 진단서 재확인");

        get("/api/claims", customer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].claimId").value(claimId))
                .andExpect(jsonPath("$.items[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.items[0].rejectReason").value("DISABILITY_RATE_UNDER_50"))
                .andExpect(jsonPath("$.items[0].productShortName").value("(테스트)청구조회"))
                .andExpect(jsonPath("$.items[0].rejectMemo").doesNotExist());

        LoginUser other = new LoginUser(insertUser("CUSTOMER", "남고객"), "o@test.local", Role.CUSTOMER);
        get("/api/claims", other).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    }

    /** 페이지 값 검증: size 101, page -1 → 400 */
    @Test
    void 페이지_범위_밖이면_400() throws Exception {
        get("/api/claims?size=101", customer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        get("/api/claims?page=-1", customer).andExpect(status().isBadRequest());
    }

    // ── API 5 직원 청구 목록 ──

    /** status·type 필터에 맞는 건만, 내 청구는 피보험자 이름·서류 수와 함께 나온다 */
    @Test
    void 직원_목록_필터와_서류_수() throws Exception {
        long claimId = disabilityClaim();
        review.startReview(claimId, staff.id());
        insertDocument(claimId, "CLAIM_FORM");
        insertDocument(claimId, "DIAGNOSIS");

        String body = get("/api/admin/claims?status=REVIEWING&type=DISABILITY&size=100", staff)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].status", everyItem(is("REVIEWING"))))
                .andExpect(jsonPath("$.items[*].type", everyItem(is("DISABILITY"))))
                .andExpect(jsonPath("$.items[*].claimId", hasItem((int) claimId)))
                .andReturn().getResponse().getContentAsString();

        List<Integer> docCounts = JsonPath.read(body, "$.items[?(@.claimId == " + claimId + ")].documentCount");
        List<String> insured = JsonPath.read(body, "$.items[?(@.claimId == " + claimId + ")].insuredName");
        List<String> channel = JsonPath.read(body, "$.items[?(@.claimId == " + claimId + ")].intakeChannel");
        assertThat(docCounts).containsExactly(2);
        assertThat(insured).containsExactly(customerName);
        assertThat(channel).containsExactly("CUSTOMER");

        get("/api/admin/claims?status=PAID", staff)
                .andExpect(jsonPath("$.items[*].claimId", not(hasItem((int) claimId))));
    }

    /** 고객 토큰으로 직원 목록 → 403, 없는 상태 값 → 400 */
    @Test
    void 직원_목록_권한과_잘못된_필터() throws Exception {
        get("/api/admin/claims", customer).andExpect(status().isForbidden());
        get("/api/admin/claims?status=NOPE", staff).andExpect(status().isBadRequest());
    }

    // ── API 6 청구 상세 ──

    /** 장해 + 판정 40: 점검 4만 실패(거절 사유 안내), 사망 전용 점검 5는 목록에 없음. 판정 기록·이력·서류 포함 */
    @Test
    void 장해_상세_점검_결과와_기록() throws Exception {
        long claimId = disabilityClaim();
        review.startReview(claimId, staff.id());
        review.addAssessment(claimId, staff.id(), 40, "별표3 8.팔", "진단서 기준");
        insertDocument(claimId, "DIAGNOSIS");

        get("/api/admin/claims/" + claimId, staff)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim.status").value("REVIEWING"))
                .andExpect(jsonPath("$.contract.contractId").value(contractId))
                .andExpect(jsonPath("$.contract.insuredName").value(customerName))
                .andExpect(jsonPath("$.contract.statusOnAccidentDate").value("ACTIVE"))
                .andExpect(jsonPath("$.checkedOn").value(today().toString()))
                .andExpect(jsonPath("$.checks.length()").value(5)) // 장해 대상 1·2·3·4·6
                .andExpect(jsonPath("$.checks[?(@.check == 'DISABILITY_RATE_50')].passed").value(false))
                .andExpect(jsonPath("$.checks[?(@.check == 'DISABILITY_RATE_50')].rejectReason")
                        .value("DISABILITY_RATE_UNDER_50"))
                .andExpect(jsonPath("$.checks[?(@.check == 'COVERED_ON_ACCIDENT_DATE')].passed").value(true))
                .andExpect(jsonPath("$.checks[?(@.check == 'BENEFICIARY_MATCH')]").isEmpty())
                .andExpect(jsonPath("$.assessments[0].disabilityRate").value(40))
                .andExpect(jsonPath("$.history[*].toStatus", contains("RECEIVED", "REVIEWING"))) // value(List.of)는 6.2에서 타입 변환 실패
                .andExpect(jsonPath("$.documents[0].docType").value("DIAGNOSIS"))
                .andExpect(jsonPath("$.documents[0].verified").value(false))
                .andExpect(jsonPath("$.payout").doesNotExist());
    }

    /** 상세가 "모두 통과"면 실제 승인도 통과한다 (같은 판정 함수). 승인 후 상세에 지급건이 보인다 */
    @Test
    void 사망_상세_점검이_통과면_승인도_통과_후_지급건_표시() throws Exception {
        long claimId = intake.receiveDeath(staff, contractId, ACCIDENT, "이수익", ClaimantRelation.SPOUSE).getId();
        review.startReview(claimId, staff.id());

        get("/api/admin/claims/" + claimId, staff)
                .andExpect(jsonPath("$.checks.length()").value(4)) // 사망 대상 1·2·5·6
                .andExpect(jsonPath("$.checks[*].passed", everyItem(is(true))));

        review.approve(claimId, staff.id()); // 상세 결과와 같으면 예외 없음

        get("/api/admin/claims/" + claimId, staff)
                .andExpect(jsonPath("$.claim.status").value("APPROVED"))
                .andExpect(jsonPath("$.payout.amount").value(10000000))
                .andExpect(jsonPath("$.payout.status").value("PENDING"));
    }

    /** 수익자가 아닌 사람이 청구 → 상세에서 점검 5 실패로 미리 보인다 */
    @Test
    void 사망_상세_수익자_불일치_미리_표시() throws Exception {
        long claimId = intake.receiveDeath(staff, contractId, ACCIDENT, "박타인", ClaimantRelation.SPOUSE).getId();

        get("/api/admin/claims/" + claimId, staff)
                .andExpect(jsonPath("$.checks[?(@.check == 'BENEFICIARY_MATCH')].passed").value(false))
                .andExpect(jsonPath("$.checks[?(@.check == 'BENEFICIARY_MATCH')].rejectReason")
                        .value("BENEFICIARY_MISMATCH"));
    }

    @Test
    void 없는_청구_상세_404() throws Exception {
        get("/api/admin/claims/999999", staff).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CLAIM_NOT_FOUND"));
    }

    // ── API 15 계약 찾기 ──

    /** 계약번호는 정확히(소문자도), 이름은 부분 일치. 사망 청구가 진행 중이면 표시 */
    @Test
    void 계약번호_이름으로_찾기_사망_청구_진행_표시() throws Exception {
        String contractNo = jdbc.queryForObject("SELECT contract_no FROM contract WHERE id = ?", String.class, contractId);

        get("/api/admin/contracts?q=" + contractNo.toLowerCase(), staff)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].contractId").value(contractId))
                .andExpect(jsonPath("$.items[0].insuredBirthDate").value("1996-03-01"))
                .andExpect(jsonPath("$.items[0].hasActiveDeathClaim").value(false));

        intake.receiveDeath(staff, contractId, ACCIDENT, "이수익", ClaimantRelation.SPOUSE);

        get("/api/admin/contracts?q=" + customerName.substring(1), staff) // 이름 뒷부분만
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].insuredName").value(customerName))
                .andExpect(jsonPath("$.items[0].hasActiveDeathClaim").value(true));
    }

    /** 검색어 1글자 → 400, % 는 와일드카드가 아니라 글자 그대로, 한 페이지 최대 20 */
    @Test
    void 계약_찾기_입력_제한() throws Exception {
        get("/api/admin/contracts?q=조", staff).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        get("/api/admin/contracts?q=%25%25", staff).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0)); // %% 로 전체 고객이 나오면 안 됨
        get("/api/admin/contracts?q=조회&size=21", staff).andExpect(status().isBadRequest());
        get("/api/admin/contracts?q=조회", customer).andExpect(status().isForbidden());
    }

    // ── API 16 지급 목록 ──

    /** 사망 승인 → PENDING 목록에 있고 PAID 목록에는 없다 */
    @Test
    void 지급_목록_상태_필터() throws Exception {
        long claimId = intake.receiveDeath(staff, contractId, ACCIDENT, "이수익", ClaimantRelation.SPOUSE).getId();
        review.startReview(claimId, staff.id());
        long payoutId = review.approve(claimId, staff.id()).payout().getId();

        String body = get("/api/admin/payouts?status=PENDING&size=100", staff)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].status", everyItem(is("PENDING"))))
                .andExpect(jsonPath("$.items[*].payoutId", hasItem((int) payoutId)))
                .andReturn().getResponse().getContentAsString();
        List<Integer> amounts = JsonPath.read(body, "$.items[?(@.payoutId == " + payoutId + ")].amount");
        List<String> claimant = JsonPath.read(body, "$.items[?(@.payoutId == " + payoutId + ")].claimantName");
        assertThat(amounts).containsExactly(10000000);
        assertThat(claimant).containsExactly("이수익");

        get("/api/admin/payouts?status=PAID&size=100", staff)
                .andExpect(jsonPath("$.items[*].payoutId", not(hasItem((int) payoutId))));
    }

    // ── 도우미 ──

    private long disabilityClaim() {
        return intake.receiveDisability(customer, contractId, ACCIDENT, "작업 중 손목 절단").getId();
    }

    private ResultActions get(String url, LoginUser who) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(url)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.issue(who)));
    }

    private LocalDate today() {
        return jdbc.queryForObject("SELECT business_date FROM system_clock WHERE id = 1", LocalDate.class);
    }

    /** 서류 정보 1줄 (업로드 API는 다음 이슈라 직접 넣음) */
    private void insertDocument(long claimId, String docType) {
        jdbc.update("""
                INSERT INTO claim_document (claim_id, doc_type, file_name, content_type, size_bytes, uploaded_by)
                VALUES (?, ?, ?, 'application/pdf', 1024, ?)
                """, claimId, docType, docType.toLowerCase() + ".pdf", customer.id());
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
                VALUES ('T000070', '(테스트)청구조회', 'PT00070') ON CONFLICT DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO product_version (product_code, effective_from)
                VALUES ('T000070', DATE '2026-01-01') ON CONFLICT DO NOTHING
                """);
        return jdbc.queryForObject("SELECT id FROM product_version WHERE product_code = 'T000070'", Long.class);
    }

    private long insertUser(String role, String name) {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', ?, DATE '1996-03-01', 'M', ?) RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local", name, role);
    }
}
