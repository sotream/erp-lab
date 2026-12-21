package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import lab.erp.billing.invoice.LateFees.Kind;
import lab.erp.billing.invoice.LateFees.Line;
import lab.erp.billing.invoice.LateFees.Payment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The pure fee function of design D7, {@code LateFees.newLines(amount, dueDate, payments, existingLines,
 * businessDate)}, with the numbers of the late-fees spec. Assumed shape (task 3.2 may only rename types):
 * {@code Payment(paidOn, amount)}, {@code Line(feeDate, kind, amount)}, {@code enum Kind {ONE_OFF, DAILY}}, all
 * nested in {@code LateFees}; it returns only the lines to add.
 */
class LateFeesTest {

    static final LocalDate DUE = LocalDate.of(2027, 2, 1);
    static final BigDecimal A = new BigDecimal("316.67");

    static LocalDate d(String s) { return LocalDate.parse(s); }

    static BigDecimal m(String s) { return new BigDecimal(s); }

    static Line one(String date, String amount) { return new Line(d(date), Kind.ONE_OFF, m(amount)); }

    static Line daily(String date, String amount) { return new Line(d(date), Kind.DAILY, m(amount)); }

    static Payment paid(String on, String amount) { return new Payment(d(on), m(amount)); }

    static List<Line> lines(BigDecimal amount, LocalDate due, List<Payment> payments, List<Line> existing, String bd) {
        return LateFees.newLines(amount, due, payments, existing, d(bd));
    }

    /** "2027-02-02 DAILY 0.16", by date with the one-off first, amounts at two decimals. */
    static List<String> show(List<Line> lines) {
        return lines.stream()
                .sorted(Comparator.comparing(Line::feeDate).thenComparing(l -> l.kind() == Kind.DAILY))
                .map(l -> l.feeDate() + " " + l.kind() + " " + l.amount().setScale(2).toPlainString()).toList();
    }

    static BigDecimal sum(List<Line> lines) {
        return lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void firstOverdueDay() {
        var out = lines(A, DUE, List.of(), List.of(), "2027-02-02");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 10.00");
    }

    @Test
    void markedLateAfterMissedRuns() {
        var out = lines(A, DUE, List.of(), List.of(), "2027-02-05");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16",
                "2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.16");
        assertThat(sum(out)).isEqualByComparingTo("10.48");
    }

    @Test
    void firstTwoOverdueDays() {
        var out = lines(A, DUE, List.of(), List.of(), "2027-02-04");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
        assertThat(sum(out)).isEqualByComparingTo("10.32");
    }

    @Test
    void dailyLinesStartAfterTheLastStoredLine() {
        var existing = List.of(one("2027-02-02", "10.00"), daily("2027-02-02", "0.16"));
        assertThat(show(lines(A, DUE, List.of(), existing, "2027-02-05")))
                .containsExactly("2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.16");
    }

    @Test
    void sameOrEarlierBusinessDateAddsNothing() {
        var existing = List.of(one("2027-02-02", "10.00"), daily("2027-02-02", "0.16"), daily("2027-02-03", "0.16"));
        assertThat(lines(A, DUE, List.of(), existing, "2027-02-04")).isEmpty();
        assertThat(lines(A, DUE, List.of(), existing, "2027-02-03")).isEmpty();
        assertThat(lines(A, DUE, List.of(), existing, "2027-02-01")).isEmpty();
    }

    @Test
    void partialPaymentLowersTheDailyFeeFromTheNextDay() {
        var out = lines(A, DUE, List.of(paid("2027-02-03", "200.00")), List.of(), "2027-02-05");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16",
                "2027-02-03 DAILY 0.16", "2027-02-04 DAILY 0.06");
    }

    @Test
    void paymentDatedYesterdayRecordedTodayAfterTheRun() {
        // the run on 2027-02-04 charged 2027-02-03 (0.16); the payment dated 02-03 arrives later that day
        var existing = List.of(one("2027-02-02", "10.00"), daily("2027-02-02", "0.16"), daily("2027-02-03", "0.16"));
        assertThat(lines(A, DUE, List.of(paid("2027-02-03", "316.67")), existing, "2027-02-05")).isEmpty();
    }

    @Test
    void aPaymentOnTheDayItselfDoesNotLowerThatDaysFee() {
        var out = lines(A, DUE, List.of(paid("2027-02-03", "316.67")), List.of(), "2027-02-10");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
        assertThat(sum(out)).isEqualByComparingTo("10.32");
    }

    @Test
    void backdatedPaymentChangesNoStoredLine() {
        var existing = List.of(one("2027-02-02", "10.00"), daily("2027-02-02", "0.16"), daily("2027-02-03", "0.16"));
        assertThat(lines(A, DUE, List.of(paid("2027-02-01", "316.67")), existing, "2027-02-10")).isEmpty();
    }

    @Test
    void paymentOverTheAmountNeverMakesTheBaseNegative() {
        var out = lines(A, DUE, List.of(paid("2027-02-01", "326.99")), List.of(one("2027-02-02", "10.00")), "2027-02-10");
        assertThat(out).isEmpty();
    }

    @Test
    void leapDayCounts() {
        var out = lines(A, d("2028-02-28"), List.of(), List.of(), "2028-03-02");
        assertThat(show(out)).containsExactly("2028-02-29 ONE_OFF 10.00", "2028-02-29 DAILY 0.16", "2028-03-01 DAILY 0.16");
    }

    @Test
    void capReached() {
        List<Line> stored = new ArrayList<>(List.of(one("2027-02-02", "10.00")));
        for (LocalDate day = d("2027-02-02"); !day.isAfter(d("2027-06-16")); day = day.plusDays(1)) {
            stored.add(daily(day.toString(), "0.16"));
        }
        assertThat(sum(stored)).isEqualByComparingTo("31.60");

        var onThe18th = lines(A, DUE, List.of(), stored, "2027-06-18");
        assertThat(show(onThe18th)).containsExactly("2027-06-17 DAILY 0.07");

        stored.addAll(onThe18th);
        assertThat(sum(stored)).isEqualByComparingTo("31.67");
        assertThat(lines(A, DUE, List.of(), stored, "2027-06-19")).isEmpty();
        assertThat(lines(A, DUE, List.of(), stored, "2028-01-01")).isEmpty();
    }

    @Test
    void capReachedFromScratchStopsAtTheCap() {
        assertThat(sum(lines(A, DUE, List.of(), List.of(), "2027-06-17"))).isEqualByComparingTo("31.60");
        assertThat(sum(lines(A, DUE, List.of(), List.of(), "2027-06-18"))).isEqualByComparingTo("31.67");
        assertThat(sum(lines(A, DUE, List.of(), List.of(), "2030-01-01"))).isEqualByComparingTo("31.67");
    }

    @Test
    void capBelowTheOneOffFee() {
        var out = lines(m("50.00"), DUE, List.of(), List.of(), "2027-03-15");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 5.00");
    }

    @Test
    void capRounding() {
        // 316.65 x 10 % = 31.665, half-even gives 31.66 (half-up would give 31.67)
        var out = lines(m("316.65"), DUE, List.of(), List.of(), "2030-01-01");
        assertThat(sum(out)).isEqualByComparingTo("31.66");
    }

    @ParameterizedTest(name = "half-even on the daily fee: unpaid {0} gives {1}")
    @CsvSource({"30.00,0.02", "50.00,0.02", "70.00,0.04", "116.67,0.06"})
    void halfEvenOnTheDailyFee(String unpaid, String fee) {
        // pay the rest on the due date, so the base of the first overdue day is the unpaid amount
        var payment = paid("2027-02-01", A.subtract(m(unpaid)).toPlainString());
        var out = lines(A, DUE, List.of(payment), List.of(one("2027-02-02", "10.00")), "2027-02-03");
        assertThat(show(out)).containsExactly("2027-02-02 DAILY " + fee);
    }

    @Test
    void dailyFeeThatRoundsToZero() {
        var out = lines(A, DUE, List.of(paid("2027-02-01", "306.67")), List.of(one("2027-02-02", "10.00")), "2027-02-10");
        assertThat(out).isEmpty(); // 10.00 x 0.0005 = 0.005, half-even 0.00: not stored
    }

    @Test
    void capOfZeroStoresNothing() {
        assertThat(lines(m("0.04"), DUE, List.of(), List.of(), "2027-02-02")).isEmpty();
        assertThat(lines(m("0.04"), DUE, List.of(), List.of(), "2027-03-01")).isEmpty();
    }

    @Test
    void feesStopWhenTheAmountIsPaid() {
        var out = lines(A, DUE, List.of(paid("2027-02-03", "316.67")), List.of(), "2027-02-10");
        assertThat(show(out)).containsExactly("2027-02-02 ONE_OFF 10.00", "2027-02-02 DAILY 0.16", "2027-02-03 DAILY 0.16");
    }
}
