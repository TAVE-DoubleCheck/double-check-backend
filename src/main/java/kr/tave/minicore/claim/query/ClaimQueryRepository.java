package kr.tave.minicore.claim.query;

// 새 파일 (#70): 청구·지급 조회 전용 SQL (JdbcTemplate). 화면에 필요한 이름·상품명·서류 수를 JOIN 한 번으로 가져온다.
//   JPA 엔티티로 목록을 만들면 줄마다 계약·사용자·상품을 따로 읽게 된다(N+1) → 목록은 SQL로 직접 읽는다.
//   변경 로직(접수·심사·지급)은 여기를 쓰지 않는다. 쓰기는 JPA, 목록 읽기는 SQL로 나눈다.
//   필터 조건은 고정 문자열 조각만 붙이고 값은 항상 바인딩 파라미터로 넘긴다 (SQL 주입 방지).

import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.ClaimantRelation;
import kr.tave.minicore.claim.domain.IntakeChannel;
import kr.tave.minicore.claim.domain.PayoutStatus;
import kr.tave.minicore.contract.domain.ContractStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 청구·지급 조회 SQL */
@Repository
public class ClaimQueryRepository {

    // 계약 → 피보험자(users) → 상품 이름. 목록 쿼리가 함께 쓰는 JOIN
    private static final String CONTRACT_JOIN = """
            JOIN contract k        ON k.id = c.contract_id
            JOIN users u           ON u.id = k.user_id
            JOIN product_version v ON v.id = k.version_id
            JOIN product p         ON p.product_code = v.product_code
            """;

    // 서류 수: uq_claim_document(claim_id, doc_type) 인덱스로 청구별로 바로 센다
    private static final String DOC_COUNT =
            "(SELECT count(*) FROM claim_document d WHERE d.claim_id = c.id) AS doc_count";

    private final NamedParameterJdbcTemplate jdbc;

    public ClaimQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 한 페이지 결과 */
    public record Page<T>(List<T> items, long total) {
    }

    // ── API 2 내 청구 목록 ──

    /** 로그인 사용자의 계약에 걸린 청구만. 최신 접수 순 */
    public Page<ClaimViews.MyClaimItem> myClaims(long userId, int page, int size) {
        String where = " WHERE k.user_id = :userId";
        MapSqlParameterSource p = new MapSqlParameterSource("userId", userId);
        List<ClaimViews.MyClaimItem> items = jdbc.query("""
                SELECT c.id, c.contract_id, k.contract_no, p.short_name, c.type, c.status, c.accident_date,
                       c.received_on, c.decided_on, c.reject_reason, %s
                FROM claim c
                %s %s
                ORDER BY c.id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(DOC_COUNT, CONTRACT_JOIN, where), paging(p, page, size),
                (rs, i) -> new ClaimViews.MyClaimItem(
                        rs.getLong("id"), rs.getLong("contract_id"), rs.getString("contract_no"),
                        rs.getString("short_name"), ClaimType.valueOf(rs.getString("type")),
                        ClaimStatus.valueOf(rs.getString("status")), date(rs, "accident_date"),
                        date(rs, "received_on"), date(rs, "decided_on"), rs.getString("reject_reason"),
                        rs.getInt("doc_count")));
        return new Page<>(items, count("FROM claim c " + CONTRACT_JOIN + where, p));
    }

    // ── API 5 직원 청구 목록 ──

    /** 상태·종류 필터(없으면 전체). 최신 접수 순 */
    public Page<ClaimViews.AdminClaimItem> adminClaims(ClaimStatus status, ClaimType type, int page, int size) {
        List<String> conditions = new ArrayList<>();
        MapSqlParameterSource p = new MapSqlParameterSource();
        if (status != null) {
            conditions.add("c.status = :status");
            p.addValue("status", status.name());
        }
        if (type != null) {
            conditions.add("c.type = :type");
            p.addValue("type", type.name());
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        List<ClaimViews.AdminClaimItem> items = jdbc.query("""
                SELECT c.id, c.contract_id, k.contract_no, u.name AS insured_name, p.short_name, c.type, c.status,
                       c.claimant_name, c.claimant_relation, c.intake_channel, c.accident_date, c.received_on, %s
                FROM claim c
                %s %s
                ORDER BY c.id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(DOC_COUNT, CONTRACT_JOIN, where), paging(p, page, size),
                (rs, i) -> new ClaimViews.AdminClaimItem(
                        rs.getLong("id"), rs.getLong("contract_id"), rs.getString("contract_no"),
                        rs.getString("insured_name"), rs.getString("short_name"),
                        ClaimType.valueOf(rs.getString("type")), ClaimStatus.valueOf(rs.getString("status")),
                        rs.getString("claimant_name"), ClaimantRelation.valueOf(rs.getString("claimant_relation")),
                        IntakeChannel.valueOf(rs.getString("intake_channel")), date(rs, "accident_date"),
                        date(rs, "received_on"), rs.getInt("doc_count")));
        return new Page<>(items, count("FROM claim c " + CONTRACT_JOIN + where, p));
    }

    // ── API 16 지급 목록 ──

    /** 지급 상태 필터(없으면 전체). 최신 지급건 순 */
    public Page<ClaimViews.PayoutItem> payouts(PayoutStatus status, int page, int size) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        String where = "";
        if (status != null) {
            where = " WHERE po.status = :status";
            p.addValue("status", status.name());
        }
        String from = "FROM payout po JOIN claim c ON c.id = po.claim_id " + CONTRACT_JOIN + where;
        List<ClaimViews.PayoutItem> items = jdbc.query("""
                SELECT po.id, po.claim_id, c.contract_id, k.contract_no, u.name AS insured_name, c.claimant_name,
                       c.claimant_relation, po.amount, po.status, po.approved_on, po.paid_on
                %s
                ORDER BY po.id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(from), paging(p, page, size),
                (rs, i) -> new ClaimViews.PayoutItem(
                        rs.getLong("id"), rs.getLong("claim_id"), rs.getLong("contract_id"),
                        rs.getString("contract_no"), rs.getString("insured_name"), rs.getString("claimant_name"),
                        ClaimantRelation.valueOf(rs.getString("claimant_relation")), rs.getLong("amount"),
                        PayoutStatus.valueOf(rs.getString("status")), date(rs, "approved_on"),
                        date(rs, "paid_on")));
        return new Page<>(items, count(from, p));
    }

    // ── API 15 계약 찾기 ──

    /** 계약번호 정확히 일치(대소문자 무시) 또는 피보험자 이름 부분 일치. 최신 계약 순 */
    public Page<ClaimViews.ContractSearchItem> searchContracts(String q, int page, int size) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("no", q.toUpperCase())
                .addValue("pattern", "%" + escapeLike(q) + "%"); // 사용자가 넣은 % _ 는 글자 그대로 검색
        String from = """
                FROM contract k
                JOIN users u           ON u.id = k.user_id
                JOIN product_version v ON v.id = k.version_id
                JOIN product p         ON p.product_code = v.product_code
                WHERE k.contract_no = :no OR u.name LIKE :pattern ESCAPE '\\'
                """;
        List<ClaimViews.ContractSearchItem> items = jdbc.query("""
                SELECT k.id, k.contract_no, u.name AS insured_name, u.birth_date, p.product_code, p.short_name,
                       k.status, k.contract_date, k.insured_amount, k.beneficiary_name, k.beneficiary_relation,
                       EXISTS (SELECT 1 FROM claim c
                               WHERE c.contract_id = k.id AND c.type = 'DEATH' AND c.status <> 'REJECTED')
                           AS has_active_death_claim
                %s
                ORDER BY k.id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(from), paging(p, page, size),
                (rs, i) -> new ClaimViews.ContractSearchItem(
                        rs.getLong("id"), rs.getString("contract_no"), rs.getString("insured_name"),
                        date(rs, "birth_date"), rs.getString("product_code"), rs.getString("short_name"),
                        ContractStatus.valueOf(rs.getString("status")), date(rs, "contract_date"),
                        rs.getLong("insured_amount"), rs.getString("beneficiary_name"),
                        rs.getString("beneficiary_relation"), rs.getBoolean("has_active_death_claim")));
        return new Page<>(items, count(from, p));
    }

    // ── API 6 청구 상세에 쓰는 조각 ──

    /** 계약번호·피보험자 이름·상품 (엔티티에 없는 칸) */
    public record ContractNames(String contractNo, String insuredName, String productCode, String productShortName) {
    }

    public Optional<ContractNames> contractNames(long contractId) {
        return jdbc.query("""
                SELECT k.contract_no, u.name, p.product_code, p.short_name
                FROM contract k
                JOIN users u           ON u.id = k.user_id
                JOIN product_version v ON v.id = k.version_id
                JOIN product p         ON p.product_code = v.product_code
                WHERE k.id = :id
                """, new MapSqlParameterSource("id", contractId),
                (rs, i) -> new ContractNames(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .stream().findFirst();
    }

    /** 청구의 서류 정보 (PDF 내용 BYTEA는 다른 테이블이라 읽지 않음). 종류 이름 순 */
    public List<ClaimViews.DocumentItem> documents(long claimId) {
        return jdbc.query("""
                SELECT id, doc_type, file_name, size_bytes, uploaded_by, uploaded_at, is_verified,
                       verified_by, verified_at
                FROM claim_document
                WHERE claim_id = :claimId
                ORDER BY doc_type
                """, new MapSqlParameterSource("claimId", claimId),
                (rs, i) -> new ClaimViews.DocumentItem(
                        rs.getLong("id"), rs.getString("doc_type"), rs.getString("file_name"),
                        rs.getLong("size_bytes"), rs.getLong("uploaded_by"), instant(rs, "uploaded_at"),
                        rs.getBoolean("is_verified"), (Long) rs.getObject("verified_by", Long.class),
                        instant(rs, "verified_at")));
    }

    // ── 공통 ──

    private static MapSqlParameterSource paging(MapSqlParameterSource p, int page, int size) {
        return p.addValue("limit", size).addValue("offset", (long) page * size); // long: 큰 page에서 int 넘침 방지
    }

    private long count(String fromWhere, MapSqlParameterSource p) {
        Long n = jdbc.queryForObject("SELECT count(*) " + fromWhere, p, Long.class);
        return n == null ? 0 : n;
    }

    /** LIKE 특수문자(\ % _) 앞에 \ 를 붙여 글자 그대로 찾게 한다 */
    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static LocalDate date(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }
}
