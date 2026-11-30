package kr.tave.minicore.ledger;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.daily.DailyWorkException;
import kr.tave.minicore.daily.DailyWorkService;
import kr.tave.minicore.daily.DailyWorkStage;
import kr.tave.minicore.daily.DailyWorkStep;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"ingest.run-on-startup=false", "daily.contract-steps.enabled=false"})
@Import(LedgerReconciliationIntegrationTest.Steps.class)
@Testcontainers
@Transactional
class LedgerReconciliationIntegrationTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired JdbcTemplate jdbc;
    @Autowired LedgerService ledger;
    @Autowired LedgerReconciliationService service;
    @Autowired LedgerReconciliationStep step;
    @Autowired DailyWorkService daily;
    @Autowired ClockService clock;
    @Autowired Probe probe;

    private static final LocalDate PAID_ON = LocalDate.of(2026, 11, 2);
    private long staffId;
    private long contractId;
    private long otherContractId;
    private record Source(boolean outgoing, long id, long amount) { }

    @BeforeEach
    void prepare() {
        probe.autoDebit = date -> { };
        String code = "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        jdbc.update("INSERT INTO product(product_code, short_name, terms_code) VALUES (?, ?, ?)", code, code, code);
        long version = jdbc.queryForObject("""
                INSERT INTO product_version(product_code, effective_from)
                VALUES (?, DATE '2026-01-01') RETURNING id
                """, Long.class, code);
        staffId = jdbc.queryForObject("""
                INSERT INTO users(email, password_hash, name, birth_date, sex, role)
                VALUES (?, 'hash', 'reconciliation-test', DATE '1996-01-01', 'M', 'ADMIN') RETURNING id
                """, Long.class, UUID.randomUUID() + "@test.local");
        contractId = contract(version);
        otherContractId = contract(version);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void matchingEntryIsBalancedAndNotModified(boolean outgoing) {
        Source source = source(outgoing, true);
        LedgerEntry entry = record(source);
        assertThat(service.reconcile(PAID_ON).isBalanced()).isTrue();
        assertThat(jdbc.queryForObject("SELECT amount FROM ledger WHERE id = ?", Long.class, entry.getId()))
                .isEqualTo(source.amount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingEntryIncludesExpectedSourceValues(boolean outgoing) {
        Source source = source(outgoing, true);
        var result = service.reconcile(PAID_ON);
        assertThat(result.isBalanced()).isFalse();
        assertThat(result.throughDate()).isEqualTo(PAID_ON);
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.type()).isEqualTo(ReconciliationIssue.Type.MISSING_ENTRY);
            assertThat(issue.sourceType()).isEqualTo(outgoing ? "PAYOUT" : "PREMIUM_BILL");
            assertThat(issue.sourceId()).isEqualTo(source.id());
            assertThat(issue.ledgerId()).isNull();
            assertThat(issue.sourceAmount()).isEqualTo(source.amount());
            assertThat(issue.sourcePaidOn()).isEqualTo(PAID_ON);
            assertThat(issue.sourceContractId()).isEqualTo(contractId);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void dateBoundaryIsInclusiveAndFutureRecordsAreExcluded(boolean outgoing) {
        Source source = source(outgoing, true);
        assertThat(service.reconcile(PAID_ON.minusDays(1)).isBalanced()).isTrue();
        assertThat(service.reconcile(PAID_ON).issues()).hasSize(1);
        assertThat(service.reconcile(PAID_ON.plusDays(1)).issues()).hasSize(1);
        record(source);
        assertThat(service.reconcile(PAID_ON.minusDays(1)).isBalanced()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unpaidSourceWithoutEntryIsNotAnIssue(boolean outgoing) {
        source(outgoing, false);
        assertThat(service.reconcile(PAID_ON).isBalanced()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"false,CONTRACT_MISMATCH", "true,CONTRACT_MISMATCH",
            "false,AMOUNT_MISMATCH", "true,AMOUNT_MISMATCH",
            "false,DATE_MISMATCH", "true,DATE_MISMATCH",
            "false,STATUS_MISMATCH", "true,STATUS_MISMATCH"})
    void detectsCorruptionEvenWhenOnlyOneDateIsWithinCutoff(boolean outgoing, ReconciliationIssue.Type type) {
        Source source = source(outgoing, true);
        LedgerEntry entry = record(source);
        // 테스트 소유자만 트리거를 잠시 우회한다. 테스트 롤백이 DDL과 잘못된 데이터를 함께 복구한다.
        jdbc.execute("ALTER TABLE ledger DISABLE TRIGGER USER");
        switch (type) {
            case CONTRACT_MISMATCH -> jdbc.update("UPDATE ledger SET contract_id = ? WHERE id = ?", otherContractId, entry.getId());
            case AMOUNT_MISMATCH -> jdbc.update("UPDATE ledger SET amount = amount + 1 WHERE id = ?", entry.getId());
            case DATE_MISMATCH -> jdbc.update("UPDATE ledger SET occurred_on = ? WHERE id = ?", PAID_ON.plusDays(1), entry.getId());
            case STATUS_MISMATCH -> {
                String table = outgoing ? "payout" : "premium_bill";
                jdbc.execute("ALTER TABLE " + table + " DISABLE TRIGGER USER");
                jdbc.update("UPDATE " + table + " SET status = ?, paid_on = NULL, "
                        + (outgoing ? "paid_by" : "paid_channel") + " = NULL WHERE id = ?",
                        outgoing ? "PENDING" : "ISSUED", source.id());
            }
            default -> throw new IllegalArgumentException("Unexpected test case");
        }
        var result = service.reconcile(PAID_ON);
        assertThat(result.issues()).anySatisfy(issue -> {
            assertThat(issue.type()).isEqualTo(type);
            assertThat(issue.sourceId()).isEqualTo(source.id());
            assertThat(issue.ledgerId()).isEqualTo(entry.getId());
            assertThat(issue.ledgerAmount()).isEqualTo(type == ReconciliationIssue.Type.AMOUNT_MISMATCH
                    ? source.amount() + 1 : source.amount());
        });
    }

    @Test
    void rejectsNullDate() {
        assertThatThrownBy(() -> service.reconcile(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void dailyFailureRollsBackDateAndCompletedPayment() {
        Source source = source(false, false);
        LocalDate initial = clock.today();
        probe.autoDebit = date -> markPaid(source, date);
        assertThatThrownBy(() -> daily.advanceTo(initial.plusDays(1)))
                .isInstanceOfSatisfying(DailyWorkException.class, failure -> {
                    assertThat(failure.failedDate()).isEqualTo(initial.plusDays(1));
                    assertThat(failure.getCause()).isInstanceOfSatisfying(ReconciliationException.class,
                            cause -> assertThat(cause.result().issues()).anySatisfy(issue -> {
                                assertThat(issue.sourceId()).isEqualTo(source.id());
                                assertThat(issue.type()).isEqualTo(ReconciliationIssue.Type.MISSING_ENTRY);
                            }));
                });
        assertThat(clock.today()).isEqualTo(initial);
        assertThat(jdbc.queryForObject("SELECT status FROM premium_bill WHERE id = ?", String.class, source.id()))
                .isEqualTo("ISSUED");
        // 같은 트랜잭션에서 누락 없이 기록하면 같은 날짜를 재시도할 수 있다.
        probe.autoDebit = date -> { markPaid(source, date); record(source); };
        daily.advanceTo(initial.plusDays(1));
        assertThat(clock.today()).isEqualTo(initial.plusDays(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger WHERE premium_bill_id = ?", Integer.class, source.id()))
                .isEqualTo(1);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void dailyStepRequiresCallerTransaction() {
        assertThatThrownBy(() -> step.execute(PAID_ON)).isInstanceOf(IllegalTransactionStateException.class);
    }

    private LedgerEntry record(Source source) {
        return source.outgoing() ? ledger.recordClaimPayout(source.id()) : ledger.recordPremiumIncome(source.id());
    }

    private void markPaid(Source source, LocalDate date) {
        jdbc.update("UPDATE premium_bill SET status = 'PAID', paid_on = ?, paid_channel = 'AUTO_DEBIT' WHERE id = ?",
                date, source.id());
    }

    private long contract(long version) {
        return jdbc.queryForObject("""
                INSERT INTO contract(user_id, version_id, sex, insurance_age, insured_amount, monthly_premium,
                    pay_term_plan_type, pay_term_plan_value, pay_term_years, insure_term_code,
                    applied_on, contract_date, billing_day, status, beneficiary_name, beneficiary_relation)
                VALUES (?, ?, 'M', 30, 50000000, 50000, 'FIXED_YEARS', 10, 10, '99',
                    DATE '2026-11-01', DATE '2026-11-01', 1, 'ACTIVE', 'beneficiary', 'SPOUSE') RETURNING id
                """, Long.class, staffId, version);
    }

    private Source source(boolean outgoing, boolean paid) {
        if (!outgoing) {
            long id = jdbc.queryForObject("""
                    INSERT INTO premium_bill(contract_id, installment_no, due_date, grace_end_date, amount,
                        status, paid_on, paid_channel)
                    VALUES (?, 1, DATE '2026-11-01', DATE '2027-01-31', 50000, ?, ?, ?) RETURNING id
                    """, Long.class, contractId, paid ? "PAID" : "ISSUED", paid ? PAID_ON : null, paid ? "ONLINE" : null);
            return new Source(false, id, 50000);
        }
        long claim = jdbc.queryForObject("""
                INSERT INTO claim(contract_id, type, status, accident_date, claimant_name, claimant_relation,
                    intake_channel, created_by, received_on, decided_on)
                VALUES (?, 'DEATH', 'APPROVED', DATE '2026-11-01', 'beneficiary', 'SPOUSE',
                    'STAFF', ?, DATE '2026-11-02', DATE '2026-11-02') RETURNING id
                """, Long.class, contractId, staffId);
        long id = jdbc.queryForObject("""
                INSERT INTO payout(claim_id, amount, status, approved_on, paid_on, paid_by)
                VALUES (?, 50000000, ?, DATE '2026-11-02', ?, ?) RETURNING id
                """, Long.class, claim, paid ? "PAID" : "PENDING", paid ? PAID_ON : null, paid ? staffId : null);
        return new Source(true, id, 50000000);
    }

    static class Probe {
        Consumer<LocalDate> autoDebit = date -> { };

        DailyWorkStep step(DailyWorkStage stage) {
            return new DailyWorkStep() {
                @Override public DailyWorkStage stage() { return stage; }
                @Override public void execute(LocalDate date) {
                    if (stage == DailyWorkStage.AUTO_DEBIT) autoDebit.accept(date);
                }
            };
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Steps {
        @Bean Probe probe() { return new Probe(); }
        @Bean DailyWorkStep billing(Probe p) { return p.step(DailyWorkStage.BILLING); }
        @Bean DailyWorkStep autoDebit(Probe p) { return p.step(DailyWorkStage.AUTO_DEBIT); }
        @Bean DailyWorkStep lapse(Probe p) { return p.step(DailyWorkStage.LAPSE); }
        @Bean DailyWorkStep maturity(Probe p) { return p.step(DailyWorkStage.MATURITY); }
    }
}
