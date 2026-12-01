package kr.tave.minicore.daily;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.contract.ContractFixtures;
import kr.tave.minicore.ledger.LedgerReconciliationService;
import kr.tave.minicore.ledger.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** main의 실제 계약 네 단계와 #42 장부 대사를 대체 빈 없이 연결한다. */
@SpringBootTest(properties = "ingest.run-on-startup=false")
@Testcontainers
class DailyWorkContractIntegrationTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ClockService clock;
    @Autowired DailyWorkService daily;
    @Autowired LedgerService ledger;
    @Autowired LedgerReconciliationService reconciliation;

    @Test
    void realDailyStepsIssuePayAndReconcileWithoutDuplicateEntries() {
        LocalDate initial = clock.today();
        ContractFixtures fixtures = new ContractFixtures(jdbc);
        long contract = fixtures.active(fixtures.customer(), initial, 10, true);
        long firstBill = jdbc.queryForObject(
                "SELECT id FROM premium_bill WHERE contract_id = ? AND installment_no = 1", Long.class, contract);
        // active 테스트 도우미는 PAID 청구서만 만들므로 첫 납부의 ledger도 준비한다.
        new TransactionTemplate(transactions).executeWithoutResult(status -> ledger.recordPremiumIncome(firstBill));

        LocalDate target = initial.plusMonths(1);
        daily.advanceTo(target);
        assertThat(clock.today()).isEqualTo(target);
        var bill = jdbc.queryForMap("""
                SELECT status, amount, paid_on, paid_channel FROM premium_bill
                WHERE contract_id = ? AND installment_no = 2
                """, contract);
        assertThat(bill).containsEntry("status", "PAID")
                .containsEntry("amount", ContractFixtures.PREMIUM)
                .containsEntry("paid_channel", "AUTO_DEBIT");
        assertThat(bill.get("paid_on").toString()).isEqualTo(target.toString());
        assertThat(fixtures.ledgerCount(contract)).isEqualTo(2);
        assertThat(reconciliation.reconcile(target).isBalanced()).isTrue();

        daily.advanceTo(target);
        assertThat(fixtures.ledgerCount(contract)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM premium_bill WHERE contract_id = ?",
                Integer.class, contract)).isEqualTo(2);
    }
}
