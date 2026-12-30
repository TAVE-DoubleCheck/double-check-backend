package kr.tave.minicore.contract.surrender;

import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.clock.ClockService;
import kr.tave.minicore.contract.api.BillResponse;
import kr.tave.minicore.contract.api.ContractDetailResponse;
import kr.tave.minicore.contract.domain.BillStatus;
import kr.tave.minicore.contract.domain.ContractStatus;
import kr.tave.minicore.contract.service.ContractQueryService;
import kr.tave.minicore.contract.surrender.SurrenderEstimateResponse.ExampleCondition;
import kr.tave.minicore.contract.surrender.SurrenderEstimateResponse.Now;
import kr.tave.minicore.contract.surrender.SurrenderEstimateResponse.Point;
import kr.tave.minicore.contract.surrender.SurrenderEstimateResponse.UnavailableReason;
import kr.tave.minicore.simulator.EstimateCalculator;
import kr.tave.minicore.simulator.EstimateCalculator.Surrender;
import kr.tave.minicore.simulator.ExampleBasis;
import kr.tave.minicore.simulator.SurrenderExampleRepository;
import kr.tave.minicore.simulator.SurrenderExampleRepository.ExampleSetRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 내 계약을 지금·나중에 해약하면 얼마인지 계산한다. DB에 쓰지 않고 계약 상태도 바꾸지 않는다.
 *
 * 환급금은 상품요약서 예시표에서만 읽는다 ({@link EstimateCalculator} 규칙 그대로).
 * 다른 조건으로 환산하거나 공시 시점 사이를 채우지 않는다. 산출방법서가 없어 맞는 값을 계산할 수 없기 때문이다.
 * 계약 조회 권한(남의 계약 404)은 {@link ContractQueryService}가 확인한다.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class SurrenderEstimateService {

    private final ContractQueryService contracts;
    private final SurrenderExampleRepository examples;
    private final ClockService clock;

    public SurrenderEstimateService(ContractQueryService contracts, SurrenderExampleRepository examples,
                                    ClockService clock) {
        this.contracts = contracts;
        this.examples = examples;
        this.clock = clock;
    }

    public SurrenderEstimateResponse estimate(LoginUser me, long contractId) {
        ContractDetailResponse contract = contracts.detail(me, contractId);
        LocalDate today = clock.today();
        UnavailableReason reason = unavailableReason(contract.status());
        if (reason != null) {
            return new SurrenderEstimateResponse(contractId, contract.status(), today, false, reason,
                    ExampleBasis.NOT_AVAILABLE, null, null, List.of(), SurrenderDescriptions.NOTICES);
        }

        Optional<ExampleSetRow> example = examples.findByProductCode(contract.productCode());
        List<Point> points = points(contract, example);
        Now now = now(contract, contracts.bills(me, contractId), points, today);
        List<Point> later = points.stream().filter(p -> p.date().isAfter(today) && !isNow(p, now)).toList();

        ExampleBasis basis = surrenderAt(contract, example, contract.payTermYears()).basis();
        ExampleCondition condition = basis == ExampleBasis.NOT_AVAILABLE ? null
                : example.map(e -> new ExampleCondition(String.valueOf(e.sex()), e.joinAge(), e.sumInsuredWon(),
                        e.payTermYears())).orElse(null);
        return new SurrenderEstimateResponse(contractId, contract.status(), today, true, null, basis, condition,
                now, later, SurrenderDescriptions.NOTICES);
    }

    private static UnavailableReason unavailableReason(ContractStatus status) {
        return switch (status) {
            case ACTIVE, PAID_UP -> null;
            case PENDING -> UnavailableReason.NOT_STARTED;
            case PREMIUM_WAIVED -> UnavailableReason.PREMIUM_WAIVED;
            case LAPSED, TERMINATED, VOID -> UnavailableReason.ENDED;
        };
    }

    /** 시뮬레이션과 같은 시점(1·3·5·7·10·20년·납입 완료)을 계약일 기준 날짜로 바꾼다 */
    private static List<Point> points(ContractDetailResponse c, Optional<ExampleSetRow> example) {
        List<Point> points = new ArrayList<>();
        for (int years : EstimateCalculator.checkYears(c.payTermYears())) {
            long paid = c.monthlyPremium() * years * 12L;
            Surrender s = surrenderAt(c, example, years);
            Long difference = s.amount() == null ? null : s.amount() - paid;
            points.add(new Point(years, c.contractDate().plusYears(years), paid, s.amount(), s.rate(), difference,
                    SurrenderDescriptions.later(years, s, difference)));
        }
        return points;
    }

    private static Now now(ContractDetailResponse c, List<BillResponse> bills, List<Point> points, LocalDate today) {
        long paidTotal = bills.stream().filter(b -> b.status() == BillStatus.PAID).mapToLong(BillResponse::amount).sum();
        long paidCount = c.paidInstallments();
        boolean overdue = bills.stream()
                .anyMatch(b -> b.status() != BillStatus.PAID && b.dueDate().isBefore(today));
        int elapsedMonths = (int) ChronoUnit.MONTHS.between(c.contractDate(), today);

        Point matched = points.stream()
                .filter(p -> !overdue && paidCount == p.elapsedYears() * 12L && isPointDay(p, today))
                .findFirst().orElse(null);
        Point previous = points.stream()
                .filter(p -> !p.date().isAfter(today) || p == matched)
                .reduce((first, second) -> second).orElse(null);

        Long amount = matched == null ? null : matched.amount();
        Long difference = amount == null ? null : amount - paidTotal;
        return new Now(elapsedMonths, paidCount, paidTotal, overdue, amount, matched == null ? null : matched.rate(),
                difference, previous, SurrenderDescriptions.now(paidTotal, matched, difference, previous,
                        points.stream().filter(p -> p.date().isAfter(today) && p != matched).findFirst().orElse(null)));
    }

    /**
     * 예시표의 "N년 경과"는 12×N회를 내고 다음 보험료를 내기 전이다.
     * 자동이체는 N년이 되는 날 다음 회차를 바로 내므로, 그 전날도 같은 시점으로 본다.
     */
    private static boolean isPointDay(Point p, LocalDate today) {
        return today.equals(p.date()) || today.equals(p.date().minusDays(1));
    }

    /** 전날을 "지금"으로 본 시점은 나중 목록에서 뺀다 */
    private static boolean isNow(Point p, Now now) {
        return now.previousPoint() != null && now.previousPoint().elapsedYears() == p.elapsedYears();
    }

    /** 예시표가 없으면(시드 누락 등) 금액을 지어내지 않고 NOT_AVAILABLE */
    private static Surrender surrenderAt(ContractDetailResponse c, Optional<ExampleSetRow> example, int years) {
        return example.map(e -> EstimateCalculator.surrenderAt(
                        new EstimateCalculator.Condition(c.sex().charAt(0), c.insuranceAge(), c.insuredAmount(),
                                c.payTermYears()),
                        new EstimateCalculator.ExampleSet(e.sex(), e.joinAge(), e.sumInsuredWon(), e.payTermYears(),
                                e.rows()),
                        years))
                .orElseGet(() -> new Surrender(ExampleBasis.NOT_AVAILABLE, null, null));
    }
}
