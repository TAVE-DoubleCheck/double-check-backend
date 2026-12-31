package kr.tave.minicore.customer;

import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.ClaimType;
import kr.tave.minicore.claim.domain.PayoutStatus;
import kr.tave.minicore.contract.domain.ContractStatus;
import kr.tave.minicore.customer.CustomerViews.ClaimItem;
import kr.tave.minicore.customer.CustomerViews.ContractBalance;
import kr.tave.minicore.customer.CustomerViews.ContractItem;
import kr.tave.minicore.customer.CustomerViews.CustomerInfo;
import kr.tave.minicore.customer.CustomerViews.CustomerItem;
import kr.tave.minicore.customer.CustomerViews.LedgerItem;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 고객 관리 조회 SQL. 여러 담당의 테이블을 읽기만 한다 */
@Repository
public class CustomerQueryRepository {

    private static final String CUSTOMER_WHERE = """
             FROM users u
            WHERE u.role = 'CUSTOMER'
              AND (:pattern = '%%' OR u.name ILIKE :pattern ESCAPE '\\' OR u.email ILIKE :pattern ESCAPE '\\')
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public CustomerQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    long countCustomers(String keyword) {
        return jdbc.queryForObject("SELECT count(*)" + CUSTOMER_WHERE, search(keyword), Long.class);
    }

    /** 최근 가입 순 */
    List<CustomerItem> findCustomers(String keyword, int page, int size) {
        record Row(long id, String name, String email, LocalDate birthDate, Instant joinedAt, boolean optIn,
                   long openClaims) {
        }
        List<Row> rows = jdbc.query("""
                        SELECT u.id, u.name, u.email, u.birth_date, u.created_at, u.email_opt_in,
                               (SELECT count(*) FROM claim c JOIN contract k ON k.id = c.contract_id
                                 WHERE k.user_id = u.id AND c.status IN ('RECEIVED', 'REVIEWING', 'APPROVED'))
                                   AS open_claims
                        """ + CUSTOMER_WHERE + " ORDER BY u.id DESC LIMIT :limit OFFSET :offset",
                paging(search(keyword), page, size),
                (rs, i) -> new Row(rs.getLong("id"), rs.getString("name"), rs.getString("email"),
                        date(rs, "birth_date"), instant(rs, "created_at"), rs.getBoolean("email_opt_in"),
                        rs.getLong("open_claims")));
        Map<Long, Map<ContractStatus, Long>> statuses = contractStatuses(rows.stream().map(Row::id).toList());
        return rows.stream().map(r -> {
            Map<ContractStatus, Long> byStatus = statuses.getOrDefault(r.id(), Map.of());
            return new CustomerItem(r.id(), r.name(), r.email(), r.birthDate(), r.joinedAt(), r.optIn(),
                    byStatus.values().stream().mapToLong(Long::longValue).sum(), byStatus, r.openClaims());
        }).toList();
    }

    /** 한 페이지의 고객을 한 번에 센다 (고객마다 쿼리하지 않음) */
    private Map<Long, Map<ContractStatus, Long>> contractStatuses(List<Long> customerIds) {
        Map<Long, Map<ContractStatus, Long>> result = new HashMap<>();
        if (customerIds.isEmpty()) {
            return result;
        }
        jdbc.query("""
                SELECT user_id, status, count(*) AS n FROM contract
                 WHERE user_id IN (:ids) GROUP BY user_id, status
                """, new MapSqlParameterSource("ids", customerIds), rs -> {
            result.computeIfAbsent(rs.getLong("user_id"), id -> new EnumMap<>(ContractStatus.class))
                    .put(ContractStatus.valueOf(rs.getString("status")), rs.getLong("n"));
        });
        return result;
    }

    /** 직원 계정이면 빈 값 */
    Optional<CustomerInfo> findCustomer(long customerId) {
        return jdbc.query("""
                        SELECT id, name, email, birth_date, sex, created_at, email_opt_in
                          FROM users WHERE id = :id AND role = 'CUSTOMER'
                        """, id(customerId),
                (rs, i) -> new CustomerInfo(rs.getLong("id"), rs.getString("name"), rs.getString("email"),
                        date(rs, "birth_date"), rs.getString("sex"), instant(rs, "created_at"),
                        rs.getBoolean("email_opt_in"))).stream().findFirst();
    }

    List<ContractItem> findContracts(long customerId) {
        return jdbc.query("""
                        SELECT k.*, p.product_code, p.short_name,
                               (SELECT count(*) FROM premium_bill b
                                 WHERE b.contract_id = k.id AND b.status = 'PAID') AS paid_count,
                               (SELECT count(*) FROM premium_bill b
                                 WHERE b.contract_id = k.id AND b.status = 'OVERDUE') AS overdue_count
                          FROM contract k
                          JOIN product_version v ON v.id = k.version_id
                          JOIN product p         ON p.product_code = v.product_code
                         WHERE k.user_id = :id ORDER BY k.id DESC
                        """, id(customerId),
                (rs, i) -> new ContractItem(rs.getLong("id"), rs.getString("contract_no"),
                        rs.getString("product_code"), rs.getString("short_name"),
                        ContractStatus.valueOf(rs.getString("status")), rs.getLong("insured_amount"),
                        rs.getLong("monthly_premium"), date(rs, "applied_on"), date(rs, "contract_date"),
                        rs.getBoolean("auto_debit"), rs.getLong("paid_count"), rs.getInt("pay_term_years") * 12,
                        rs.getLong("overdue_count")));
    }

    List<ClaimItem> findClaims(long customerId) {
        return jdbc.query("""
                        SELECT c.id, c.contract_id, k.contract_no, c.type, c.status, c.accident_date, c.received_on,
                               c.decided_on, po.amount AS payout_amount, po.status AS payout_status, po.paid_on
                          FROM claim c
                          JOIN contract k     ON k.id = c.contract_id
                          LEFT JOIN payout po ON po.claim_id = c.id
                         WHERE k.user_id = :id ORDER BY c.id DESC
                        """, id(customerId),
                (rs, i) -> {
                    String payoutStatus = rs.getString("payout_status");
                    return new ClaimItem(rs.getLong("id"), rs.getLong("contract_id"), rs.getString("contract_no"),
                            ClaimType.valueOf(rs.getString("type")), ClaimStatus.valueOf(rs.getString("status")),
                            date(rs, "accident_date"), date(rs, "received_on"), date(rs, "decided_on"),
                            rs.getObject("payout_amount", Long.class),
                            payoutStatus == null ? null : PayoutStatus.valueOf(payoutStatus), date(rs, "paid_on"));
                });
    }

    /** 계약별 원본 합과 장부 합. 합계를 따로 구해 JOIN으로 행이 불어나 금액이 커지는 일을 막는다 */
    List<ContractBalance> findBalances(long customerId, LocalDate through) {
        return jdbc.query("""
                        SELECT k.id, k.contract_no,
                               (SELECT coalesce(sum(b.amount), 0) FROM premium_bill b
                                 WHERE b.contract_id = k.id AND b.status = 'PAID' AND b.paid_on <= :through) AS bills,
                               (SELECT coalesce(sum(l.amount), 0) FROM ledger l
                                 WHERE l.contract_id = k.id AND l.type = 'PREMIUM_IN'
                                   AND l.occurred_on <= :through) AS premium_in,
                               (SELECT coalesce(sum(po.amount), 0) FROM payout po JOIN claim c ON c.id = po.claim_id
                                 WHERE c.contract_id = k.id AND po.status = 'PAID' AND po.paid_on <= :through) AS payouts,
                               (SELECT coalesce(sum(l.amount), 0) FROM ledger l
                                 WHERE l.contract_id = k.id AND l.type = 'CLAIM_OUT'
                                   AND l.occurred_on <= :through) AS claim_out
                          FROM contract k WHERE k.user_id = :id ORDER BY k.id DESC
                        """, id(customerId).addValue("through", through),
                (rs, i) -> new ContractBalance(rs.getLong("id"), rs.getString("contract_no"), rs.getLong("bills"),
                        rs.getLong("premium_in"), rs.getLong("payouts"), rs.getLong("claim_out")));
    }

    long countEntries(long customerId, LocalDate through) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM ledger l JOIN contract k ON k.id = l.contract_id
                 WHERE k.user_id = :id AND l.occurred_on <= :through
                """, id(customerId).addValue("through", through), Long.class);
    }

    List<LedgerItem> findEntries(long customerId, LocalDate through, int page, int size) {
        return jdbc.query("""
                        SELECT l.id, l.contract_id, k.contract_no, l.type, l.amount, l.occurred_on,
                               b.installment_no, po.claim_id
                          FROM ledger l
                          JOIN contract k          ON k.id = l.contract_id
                          LEFT JOIN premium_bill b ON b.id = l.premium_bill_id
                          LEFT JOIN payout po      ON po.id = l.payout_id
                         WHERE k.user_id = :id AND l.occurred_on <= :through
                         ORDER BY l.occurred_on DESC, l.id DESC LIMIT :limit OFFSET :offset
                        """, paging(id(customerId).addValue("through", through), page, size),
                (rs, i) -> new LedgerItem(rs.getLong("id"), rs.getLong("contract_id"), rs.getString("contract_no"),
                        rs.getString("type"), rs.getLong("amount"), date(rs, "occurred_on"),
                        rs.getObject("installment_no", Integer.class), rs.getObject("claim_id", Long.class)));
    }

    private static MapSqlParameterSource id(long customerId) {
        return new MapSqlParameterSource("id", customerId);
    }

    /** 검색어의 \ % _ 는 글자 그대로 찾는다. 검색어가 없으면 '%%' = 전체 */
    private static MapSqlParameterSource search(String keyword) {
        String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return new MapSqlParameterSource("pattern", "%" + escaped + "%");
    }

    private static MapSqlParameterSource paging(MapSqlParameterSource p, int page, int size) {
        return p.addValue("limit", size).addValue("offset", (long) page * size);
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
