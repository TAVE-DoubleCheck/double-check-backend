package kr.tave.minicore.customer;

import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.customer.CustomerViews.ContractBalance;
import kr.tave.minicore.customer.CustomerViews.CustomerDetail;
import kr.tave.minicore.customer.CustomerViews.CustomerInfo;
import kr.tave.minicore.customer.CustomerViews.CustomerItem;
import kr.tave.minicore.customer.CustomerViews.CustomerLedger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * 직원용 고객 조회. 아무것도 바꾸지 않는다.
 *
 * 응답 하나를 여러 쿼리로 만들므로 REPEATABLE_READ로 같은 시점의 데이터만 읽는다.
 * 기본 격리 수준이면 조회 도중 납부가 끝났을 때 원본에는 있고 장부에는 없는 것처럼 보일 수 있다.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class CustomerQueryService {

    private final CustomerQueryRepository query;
    private final ClockService clock;

    public CustomerQueryService(CustomerQueryRepository query, ClockService clock) {
        this.query = query;
        this.clock = clock;
    }

    public PageResponse<CustomerItem> list(String q, int page, int size) {
        String keyword = q == null ? "" : q.strip();
        return new PageResponse<>(query.findCustomers(keyword, page, size), page, size, query.countCustomers(keyword));
    }

    public CustomerDetail detail(long customerId) {
        return new CustomerDetail(customer(customerId), query.findContracts(customerId), query.findClaims(customerId));
    }

    public CustomerLedger ledger(long customerId, int page, int size) {
        customer(customerId);
        LocalDate today = clock.today();
        List<ContractBalance> balances = query.findBalances(customerId, today);
        return new CustomerLedger(customerId, today,
                balances.stream().mapToLong(ContractBalance::premiumInTotal).sum(),
                balances.stream().mapToLong(ContractBalance::claimOutTotal).sum(),
                balances.stream().allMatch(ContractBalance::isMatched),
                balances,
                new PageResponse<>(query.findEntries(customerId, today, page, size), page, size,
                        query.countEntries(customerId, today)));
    }

    private CustomerInfo customer(long customerId) {
        return query.findCustomer(customerId)
                .orElseThrow(() -> new ApiException(ErrorCode.CUSTOMER_NOT_FOUND, "고객 없음: " + customerId));
    }
}
