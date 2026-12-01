package kr.tave.minicore.ledger;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

@Service
public class LedgerReconciliationService {
    private final EntityManager entityManager;

    public LedgerReconciliationService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    // 입출금을 한 SQL 스냅샷으로 읽어 조회 사이의 커밋으로 인한 오탐을 피한다.
    private static final String RECONCILE_SQL = """
            WITH sources AS (
                SELECT 'PREMIUM_BILL'::text AS source_type, b.id AS source_id,
                       b.contract_id, b.amount, b.paid_on, b.status, 'PREMIUM_IN'::text AS expected_type
                FROM premium_bill b
                UNION ALL
                SELECT 'PAYOUT', p.id, c.contract_id, p.amount, p.paid_on, p.status, 'CLAIM_OUT'
                FROM payout p JOIN claim c ON c.id = p.claim_id
            ), entries AS (
                SELECT l.*, CASE WHEN l.premium_bill_id IS NOT NULL
                                 THEN 'PREMIUM_BILL' ELSE 'PAYOUT' END AS ledger_source_type,
                       coalesce(l.premium_bill_id, l.payout_id) AS ledger_source_id
                FROM ledger l
            ), paired AS (
                SELECT coalesce(s.source_type,
                           CASE WHEN l.premium_bill_id IS NOT NULL THEN 'PREMIUM_BILL' ELSE 'PAYOUT' END) AS source_type,
                       coalesce(s.source_id, l.premium_bill_id, l.payout_id) AS source_id,
                       s.source_id IS NOT NULL AS source_exists,
                       l.id AS ledger_id, s.contract_id AS source_contract_id,
                       l.contract_id AS ledger_contract_id, s.amount AS source_amount,
                       l.amount AS ledger_amount, s.paid_on AS source_paid_on,
                       l.occurred_on AS ledger_occurred_on, s.status AS source_status,
                       l.type AS ledger_type, s.expected_type
                FROM sources s FULL JOIN entries l
                  ON s.source_type = l.ledger_source_type AND s.source_id = l.ledger_source_id
                WHERE s.paid_on <= :throughDate OR l.occurred_on <= :throughDate
            )
            SELECT checks.issue_type, p.source_type, p.source_id, p.ledger_id,
                   p.source_contract_id, p.ledger_contract_id, p.source_amount, p.ledger_amount,
                   p.source_paid_on, p.ledger_occurred_on, p.source_status, p.ledger_type
            FROM paired p
            CROSS JOIN LATERAL (VALUES
                ('MISSING_ENTRY', p.ledger_id IS NULL AND p.source_status = 'PAID'),
                ('MISSING_SOURCE', p.ledger_id IS NOT NULL AND NOT p.source_exists),
                ('CONTRACT_MISMATCH', p.ledger_id IS NOT NULL AND p.source_exists
                    AND p.source_contract_id IS DISTINCT FROM p.ledger_contract_id),
                ('AMOUNT_MISMATCH', p.ledger_id IS NOT NULL AND p.source_exists
                    AND p.source_amount IS DISTINCT FROM p.ledger_amount),
                ('DATE_MISMATCH', p.ledger_id IS NOT NULL AND p.source_exists
                    AND p.source_paid_on IS DISTINCT FROM p.ledger_occurred_on),
                ('STATUS_MISMATCH', p.ledger_id IS NOT NULL AND p.source_exists
                    AND p.source_status IS DISTINCT FROM 'PAID'),
                ('TYPE_MISMATCH', p.ledger_id IS NOT NULL AND p.source_exists
                    AND p.expected_type IS DISTINCT FROM p.ledger_type)
            ) AS checks(issue_type, failed)
            WHERE checks.failed
            ORDER BY p.source_type, p.source_id, p.ledger_id, checks.issue_type
            """;

    /** 기준일까지의 현재 기록을 검사한다. 과거 시점의 DB 상태를 복원하는 기능은 아니다. */
    @Transactional(readOnly = true)
    public ReconciliationResult reconcile(LocalDate throughDate) {
        Objects.requireNonNull(throughDate, "Reconciliation date is required");
        // 하루 업무의 JPA 변경도 SQL 조회 전에 반영한다. 트랜잭션 커밋은 하지 않는다.
        entityManager.flush();
        List<?> rows = entityManager.createNativeQuery(RECONCILE_SQL, Tuple.class)
                .setParameter("throughDate", throughDate).getResultList();
        List<ReconciliationIssue> issues = rows.stream().map(row -> toIssue((Tuple) row)).toList();
        Tuple totals = (Tuple) entityManager.createNativeQuery(TOTALS_SQL, Tuple.class)
                .setParameter("throughDate", throughDate).getSingleResult();
        return new ReconciliationResult(throughDate, number(totals, "premium_in_total"),
                number(totals, "claim_out_total"), issues);
    }

    private static final String TOTALS_SQL = """
            SELECT coalesce(sum(amount) FILTER (WHERE type = 'PREMIUM_IN'), 0) AS premium_in_total,
                   coalesce(sum(amount) FILTER (WHERE type = 'CLAIM_OUT'), 0) AS claim_out_total
            FROM ledger WHERE occurred_on <= :throughDate
            """;

    private ReconciliationIssue toIssue(Tuple row) {
        return new ReconciliationIssue(
                ReconciliationIssue.Type.valueOf(row.get("issue_type", String.class)),
                row.get("source_type", String.class), number(row, "source_id"), number(row, "ledger_id"),
                number(row, "source_contract_id"), number(row, "ledger_contract_id"),
                number(row, "source_amount"), number(row, "ledger_amount"),
                date(row, "source_paid_on"), date(row, "ledger_occurred_on"),
                row.get("source_status", String.class), row.get("ledger_type", String.class));
    }

    private Long number(Tuple row, String alias) {
        Number value = (Number) row.get(alias);
        return value == null ? null : value.longValue();
    }

    private LocalDate date(Tuple row, String alias) {
        Object value = row.get(alias);
        if (value == null) return null;
        return value instanceof LocalDate date ? date : ((java.sql.Date) value).toLocalDate();
    }
}
