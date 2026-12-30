package kr.tave.minicore.contract.surrender;

import kr.tave.minicore.contract.domain.ContractStatus;
import kr.tave.minicore.simulator.ExampleBasis;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 내 계약의 해약 예상 (읽기 전용). 실제 해약은 하지 않는다.
 * 값이 없는 칸은 null로 내려가고 화면은 "—"로 표시한다 (null을 생략하지 않는다).
 *
 * @param basisDate         "지금"의 기준 = 업무 날짜
 * @param available         해약 예상을 보여 줄 수 있는 계약인가. false면 now는 null, later는 빈 배열
 * @param basis             이 계약에 적용한 예시 기준. 화면은 이 값으로 금액 / 환급률 / "예시 없음"을 나눈다
 * @param exampleCondition  예시 조건. basis가 NOT_AVAILABLE이면 null
 * @param later             아직 오지 않은 공시 시점들 (가까운 순). 공시에 없는 해는 넣지 않는다
 */
public record SurrenderEstimateResponse(
        long contractId,
        ContractStatus status,
        LocalDate basisDate,
        boolean available,
        UnavailableReason unavailableReason,
        ExampleBasis basis,
        ExampleCondition exampleCondition,
        Now now,
        List<Point> later,
        List<String> notices) {

    /**
     * @param elapsedMonths     계약일부터 지난 개월 수 (끝수 버림)
     * @param paidTotal         실제로 낸 보험료 합계 (납부 완료 청구서 합)
     * @param hasOverdue        납입기일이 지났는데 안 낸 청구서가 있는가
     * @param amount            지금 해약하면 받을 예상 금액. 예시 조건과 같고 공시 시점일 때만 값이 있다
     * @param rate              지금 시점의 환급률(%). 공시 시점일 때만 값이 있다
     * @param difference        amount − paidTotal. 음수면 낸 돈보다 적게 받는다
     * @param previousPoint     가장 최근에 지난 공시 시점. 1년이 안 됐으면 null
     */
    public record Now(int elapsedMonths, long paidInstallments, long paidTotal, boolean hasOverdue,
                      Long amount, BigDecimal rate, Long difference, Point previousPoint, String description) {
    }

    /**
     * 공시 시점 하나.
     *
     * @param paidTotal 그때까지 매달 정상 납부했을 때 낸 돈
     */
    public record Point(int elapsedYears, LocalDate date, long paidTotal,
                        Long amount, BigDecimal rate, Long difference, String description) {
    }

    public record ExampleCondition(String sex, int age, long amount, int payTermYears) {
    }

    public enum UnavailableReason {
        /** 청약 중 (첫 보험료 전) */
        NOT_STARTED,
        /** 실효·종료·불성립 */
        ENDED,
        /** 납입면제 계약은 예시표의 "매달 납부" 가정과 맞지 않는다 */
        PREMIUM_WAIVED
    }
}
