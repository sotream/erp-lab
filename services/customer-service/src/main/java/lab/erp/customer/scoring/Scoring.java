package lab.erp.customer.scoring;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import lab.erp.customer.application.ApplicationStatus;
import lab.erp.customer.customer.CustomerKind;

/** Mock scoring (design D4): a pure function of the application numbers, no external call. */
public final class Scoring {

    public record Result(BigDecimal estimate, BigDecimal burden, int score, ApplicationStatus status,
                         List<String> reasons) {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MIN_DOWN_SHARE = new BigDecimal("0.10");

    private Scoring() {}

    public static Result score(CustomerKind kind, BigDecimal listPrice, BigDecimal downPayment, int termMonths,
                               BigDecimal income, BigDecimal obligations) {
        BigDecimal estimate = listPrice.subtract(downPayment)
                .divide(BigDecimal.valueOf(termMonths), 2, RoundingMode.HALF_UP);
        BigDecimal burden = obligations.add(estimate).divide(income, 4, RoundingMode.HALF_UP);
        int score = BigDecimal.ONE.subtract(burden).multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP)
                .max(BigDecimal.ZERO).min(HUNDRED).intValue();

        BigDecimal approve = kind == CustomerKind.PERSON ? new BigDecimal("0.3500") : new BigDecimal("0.1000");
        BigDecimal review = kind == CustomerKind.PERSON ? new BigDecimal("0.5000") : new BigDecimal("0.2000");
        String shown = percent(burden);
        List<String> reasons = new ArrayList<>();
        ApplicationStatus status;
        if (burden.compareTo(approve) <= 0) {
            status = ApplicationStatus.APPROVED;
            reasons.add("Monthly burden %s is within the %s limit".formatted(shown, limit(approve)));
        } else if (burden.compareTo(review) <= 0) {
            status = ApplicationStatus.IN_REVIEW;
            reasons.add("Monthly burden %s is above the %s approval limit but within the %s review limit"
                    .formatted(shown, limit(approve), limit(review)));
        } else {
            status = ApplicationStatus.REJECTED;
            reasons.add("Monthly burden %s is above the %s limit".formatted(shown, limit(review)));
        }
        if (status == ApplicationStatus.APPROVED
                && downPayment.compareTo(listPrice.multiply(MIN_DOWN_SHARE)) < 0) {
            status = ApplicationStatus.IN_REVIEW;
            reasons.add("Down payment is below 10% of the list price");
        }
        return new Result(estimate, burden, score, status, List.copyOf(reasons));
    }

    private static String percent(BigDecimal ratio) {
        return ratio.movePointRight(2).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static String limit(BigDecimal ratio) {
        return ratio.movePointRight(2).stripTrailingZeros().toPlainString() + "%";
    }
}
