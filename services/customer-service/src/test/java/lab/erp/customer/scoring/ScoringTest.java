package lab.erp.customer.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import lab.erp.customer.customer.CustomerKind;
import org.junit.jupiter.api.Test;

/**
 * Pure unit test of design D4: {@code Scoring.score(kind, listPrice, downPayment, termMonths, income, obligations)}
 * returns a result with {@code estimate()}, {@code burden()}, {@code score()}, {@code status()}, {@code reasons()}.
 * Assumed types (design names none): {@code CustomerKind} {PERSON, COMPANY} in {@code lab.erp.customer.customer};
 * numbers are BigDecimal except termMonths and score (int); status is an enum compared by name.
 */
class ScoringTest {

    static BigDecimal d(String s) { return new BigDecimal(s); }

    /** The common 24000.00 car over 48 months with 20 % down (estimate 400.00) unless a test says otherwise. */
    static String person(String down, int term, String income, String obligations) {
        return run(CustomerKind.PERSON, "24000.00", down, term, income, obligations);
    }

    static String run(CustomerKind kind, String price, String down, int term, String income, String obligations) {
        var r = Scoring.score(kind, d(price), d(down), term, d(income), d(obligations));
        return r.estimate().toPlainString() + "|" + r.burden().toPlainString() + "|" + r.score() + "|"
                + r.status().toString() + "|" + String.join(" / ", r.reasons()).toLowerCase();
    }

    static String[] parts(String s) { return s.split("\\|", -1); }

    @Test
    void scoreOfAPerson() {
        String[] p = parts(person("4800.00", 48, "4000.00", "300.00"));
        assertThat(p[0]).isEqualTo("400.00");
        assertThat(p[1]).isEqualTo("0.1750");
        assertThat(p[2]).isEqualTo("83");
    }

    @Test
    void roundingOfTheEstimate() {
        String[] p = parts(person("1000.00", 60, "4000.00", "300.00"));
        assertThat(p[0]).isEqualTo("383.33");
        assertThat(p[1]).isEqualTo("0.1708");
    }

    @Test
    void nothingFinanced() {
        String[] p = parts(person("24000.00", 48, "4000.00", "300.00"));
        assertThat(p[0]).isEqualTo("0.00");
    }

    @Test
    void scoreClampedAtZero() {
        String[] p = parts(run(CustomerKind.PERSON, "30000.00", "3000.00", 36, "1000.00", "900.00"));
        assertThat(p[1]).isEqualTo("1.6500");
        assertThat(p[2]).isEqualTo("0");
        assertThat(p[3]).isEqualTo("REJECTED");
    }

    @Test
    void approvedPerson() {
        String[] p = parts(person("4800.00", 48, "4000.00", "300.00"));
        assertThat(p[3]).isEqualTo("APPROVED");
        assertThat(p[4]).contains("burden");
    }

    @Test
    void limitsAreInclusivePersonApprovedAtExactly0_3500() {
        String[] p = parts(person("4800.00", 48, "2000.00", "300.00"));
        assertThat(p[1]).isEqualTo("0.3500");
        assertThat(p[3]).isEqualTo("APPROVED");
    }

    @Test
    void limitsAreInclusivePersonInReviewAtExactly0_5000() {
        String[] p = parts(person("4800.00", 48, "1400.00", "300.00"));
        assertThat(p[1]).isEqualTo("0.5000");
        assertThat(p[3]).isEqualTo("IN_REVIEW");
    }

    @Test
    void personJustAbove0_5000IsRejected() {
        String[] p = parts(person("4800.00", 48, "1399.00", "300.00"));
        assertThat(p[1]).isEqualTo("0.5004");
        assertThat(p[3]).isEqualTo("REJECTED");
    }

    @Test
    void limitsCompareTheRoundedBurden() {
        // (3100.40 + 400.00) / 10000.00 = 0.35004 -> 0.3500 -> still approved
        String[] p = parts(person("4800.00", 48, "10000.00", "3100.40"));
        assertThat(p[1]).isEqualTo("0.3500");
        assertThat(p[3]).isEqualTo("APPROVED");
    }

    @Test
    void lowDownPaymentGoesToReview() {
        String[] p = parts(person("1000.00", 60, "4000.00", "300.00"));
        assertThat(p[1]).isEqualTo("0.1708");
        assertThat(p[3]).isEqualTo("IN_REVIEW");
        assertThat(p[4]).contains("down payment");
    }

    @Test
    void downPaymentOfExactly10Percent() {
        // 2400.00 of 24000.00; estimate 450.00, burden 0.1875
        String[] p = parts(person("2400.00", 48, "4000.00", "300.00"));
        assertThat(p[1]).isEqualTo("0.1875");
        assertThat(p[3]).isEqualTo("APPROVED");
    }

    @Test
    void downPaymentJustBelow10PercentGoesToReview() {
        String[] p = parts(person("2399.99", 48, "4000.00", "300.00"));
        assertThat(p[3]).isEqualTo("IN_REVIEW");
        assertThat(p[4]).contains("down payment");
    }

    @Test
    void rejectedPerson() {
        String[] p = parts(run(CustomerKind.PERSON, "30000.00", "3000.00", 36, "2000.00", "800.00"));
        assertThat(p[0]).isEqualTo("750.00");
        assertThat(p[1]).isEqualTo("0.7750");
        assertThat(p[3]).isEqualTo("REJECTED");
        assertThat(p[4]).contains("burden");
    }

    @Test
    void companyThresholds() {
        String[] p = parts(run(CustomerKind.COMPANY, "60000.00", "12000.00", 48, "50000.00", "2000.00"));
        assertThat(p[0]).isEqualTo("1000.00");
        assertThat(p[1]).isEqualTo("0.0600");
        assertThat(p[2]).isEqualTo("94");
        assertThat(p[3]).isEqualTo("APPROVED");
    }

    @Test
    void companyLimitsApprovedAtExactly0_1000() {
        String[] p = parts(run(CustomerKind.COMPANY, "24000.00", "4800.00", 48, "5000.00", "100.00"));
        assertThat(p[1]).isEqualTo("0.1000");
        assertThat(p[3]).isEqualTo("APPROVED");
    }

    @Test
    void companyLimitsInReviewAtExactly0_2000() {
        String[] p = parts(run(CustomerKind.COMPANY, "24000.00", "4800.00", 48, "2500.00", "100.00"));
        assertThat(p[1]).isEqualTo("0.2000");
        assertThat(p[3]).isEqualTo("IN_REVIEW");
    }

    @Test
    void companyLimitsRejectedAt0_2001() {
        String[] p = parts(run(CustomerKind.COMPANY, "24000.00", "4800.00", 48, "10000.00", "1601.00"));
        assertThat(p[1]).isEqualTo("0.2001");
        assertThat(p[3]).isEqualTo("REJECTED");
    }
}
