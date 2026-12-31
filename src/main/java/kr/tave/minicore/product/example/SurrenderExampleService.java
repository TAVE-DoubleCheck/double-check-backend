package kr.tave.minicore.product.example;

import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.product.example.SurrenderExampleResponse.Condition;
import kr.tave.minicore.product.example.SurrenderExampleResponse.Point;
import kr.tave.minicore.product.example.SurrenderExampleResponse.Source;
import kr.tave.minicore.product.example.SurrenderExampleTableRepository.PointRow;
import kr.tave.minicore.product.example.SurrenderExampleTableRepository.SetRow;
import kr.tave.minicore.product.repository.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 해약환급금 예시표 조회 (API v0.5 N2). 공시값을 읽어 환급률·차이·설명 문장만 붙인다. */
@Service
@Transactional(readOnly = true)
public class SurrenderExampleService {

    /** premium_rate.insure_term_code: 99 = 종신, 그 외 = 가입 후 N년 */
    private static final String WHOLE_LIFE = "99";
    private static final int MONTHS = 12;

    private final ProductRepository products;
    private final SurrenderExampleTableRepository examples;

    SurrenderExampleService(ProductRepository products, SurrenderExampleTableRepository examples) {
        this.products = products;
        this.examples = examples;
    }

    public SurrenderExampleResponse examples(String productCode) {
        if (!products.existsById(productCode)) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND, "상품코드 없음: " + productCode);
        }
        SetRow set = examples.findSet(productCode).orElseThrow(() -> notFound(productCode));
        List<PointRow> rows = examples.findPoints(productCode);
        if (rows.isEmpty()) {
            throw notFound(productCode);
        }

        List<Point> points = rows.stream().map(r -> toPoint(set, r)).toList();
        PointRow first = rows.get(0);
        long monthlyPremium = first.paidTotal() / ((long) first.elapsedYears() * MONTHS);
        return new SurrenderExampleResponse(productCode,
                new Condition(set.sex(), set.joinAge(), set.amount(), set.payTermYears(),
                        insureTerm(set), monthlyPremium, set.assumedDisclosedRate()),
                points, notices(set, points), new Source(set.sourceDoc(), set.sourcePage()));
    }

    private static ApiException notFound(String productCode) {
        return new ApiException(ErrorCode.SURRENDER_EXAMPLE_NOT_FOUND,
                "해약환급금 예시표가 없는 상품입니다: " + productCode);
    }

    private static Point toPoint(SetRow set, PointRow r) {
        boolean matured = !isWholeLife(set) && r.elapsedYears() >= Integer.parseInt(set.insureTermCode());
        long difference = r.amount() - r.paidTotal();
        // 시뮬레이터(EstimateCalculator)와 같은 반올림이라 같은 시점의 환급률이 화면마다 다르지 않다
        BigDecimal rate = BigDecimal.valueOf(r.amount()).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(r.paidTotal()), 1, RoundingMode.HALF_UP);
        return new Point(r.elapsedYears(), set.joinAge() + r.elapsedYears(),
                r.elapsedYears() >= set.payTermYears(), matured, r.paidTotal(), r.minAmount(), r.amount(),
                rate, difference, describe(set, r, matured, difference));
    }

    private static String describe(SetRow set, PointRow r, boolean matured, long difference) {
        String when = matured
                ? r.elapsedYears() + "년 후 만기(" + (set.joinAge() + r.elapsedYears()) + "세)에는 "
                : r.elapsedYears() + "년 후 해약하면 ";
        if (r.amount() == 0) {
            return when + "돌려받는 돈이 없어요.";
        }
        if (difference == 0) {
            return when + "낸 돈만큼 돌려받아요.";
        }
        return when + String.format("낸 돈보다 %,d원 %s 돌려받아요.",
                Math.abs(difference), difference < 0 ? "적게" : "많이");
    }

    private static List<String> notices(SetRow set, List<Point> points) {
        List<String> notices = new ArrayList<>();
        notices.add("상품요약서에 공시된 예시예요. 나이·성별·가입금액·납입기간이 다르면 금액도 달라요.");
        notices.add("공시이율이 연 " + percent(set.assumedDisclosedRate()) + "로 유지된다고 가정한 금액이에요.");
        Point peak = points.stream().max(Comparator.comparingLong(Point::amount)).orElseThrow();
        Point last = points.get(points.size() - 1);
        // 만기형은 오래 유지해도 환급금이 줄어든다. "끝까지 내면 돌려받는다"로 읽히지 않게 알린다
        if (last.amount() < peak.amount()) {
            notices.add("공시된 시점 중 " + peak.elapsedYears() + "년 후의 환급금이 가장 많고, 그 뒤로는 줄어들어요.");
        }
        notices.add("예상 금액만 보여 드려요. 실제 해약은 이 서비스에서 지원하지 않아요.");
        return List.copyOf(notices);
    }

    private static boolean isWholeLife(SetRow set) {
        return WHOLE_LIFE.equals(set.insureTermCode());
    }

    private static String insureTerm(SetRow set) {
        return isWholeLife(set) ? "종신" : (set.joinAge() + Integer.parseInt(set.insureTermCode())) + "세 만기";
    }

    /** 0.0205 → "2.05%" */
    private static String percent(BigDecimal rate) {
        return rate.movePointRight(2).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }
}
