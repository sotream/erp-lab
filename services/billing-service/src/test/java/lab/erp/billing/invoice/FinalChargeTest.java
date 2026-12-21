package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The pure function of design D4 with the numbers of the final-invoice spec. Assumed shape (task 4.2 may only
 * rename types): {@code FinalCharge.compute(startDate, returnDate, kmPerYear, startKm, odometerKm)} returns a record
 * with {@code monthsOfUse(), kmAllowance(), kmDriven(), kmExcess()} (ints) and {@code excessCharge()} (BigDecimal,
 * scale 2); {@code FinalCharge.RATE_PER_KM} is the 0.15 constant.
 *
 * <p>Design D7 (add-billing-adjustments): the assumed signature is {@code compute(startDate, returnDate, kmPerYear,
 * startKm, odometerKm, contractEnd, monthlyPayment)} ({@code LocalDate}, {@code BigDecimal}) and {@code Charge}
 * gains {@code daysLate()} (int, 0 when not late) and {@code lateReturnCharge()} (BigDecimal scale 2, null when not
 * late).
 */
class FinalChargeTest {

    static LocalDate d(String s) { return LocalDate.parse(s); }

    static FinalCharge.Charge of(String start, String ret, int kmPerYear, int startKm, int odometer) {
        return of(start, ret, kmPerYear, startKm, odometer, 0, 0);
    }

    static FinalCharge.Charge of(String start, String ret, int kmPerYear, int startKm, int odometer, int priorKm, int billedKm) {
        return FinalCharge.compute(d(start), d(ret), kmPerYear, startKm, odometer, priorKm, billedKm, d(start).plusMonths(48),
                new BigDecimal("316.67"));
    }

    static int months(String start, String ret) { return of(start, ret, 15000, 0, 0).monthsOfUse(); }

    @Test
    void partialMonthCountsInFull() { assertThat(months("2027-01-01", "2027-08-15")).isEqualTo(8); }

    @Test
    void exactlyOnAMonthBoundary() { assertThat(months("2027-01-01", "2027-02-01")).isEqualTo(1); }

    @Test
    void returnOnTheStartDate() { assertThat(months("2027-01-01", "2027-01-01")).isEqualTo(1); }

    @Test
    void startOnAMonthEnd() {
        assertThat(months("2027-01-31", "2027-02-28")).isEqualTo(1);
        assertThat(months("2027-01-31", "2027-03-01")).isEqualTo(2);
    }

    @Test
    void monthEndSecondMonth() {
        assertThat(months("2027-01-31", "2027-03-30")).isEqualTo(2);
        assertThat(months("2027-01-31", "2027-03-31")).isEqualTo(2);
    }

    @Test
    void legacyLeaseReturnedBeforeItsStart() { assertThat(months("2027-01-01", "2026-12-20")).isEqualTo(1); }

    @Test
    void returnAfterTheTermEnd() { assertThat(months("2027-01-01", "2029-03-10")).isEqualTo(27); }

    @Test
    void leapYearMonthEnd() {
        assertThat(months("2028-01-31", "2028-02-29")).isEqualTo(1);
        assertThat(months("2028-01-31", "2028-03-01")).isEqualTo(2);
    }

    @ParameterizedTest(name = "allowanceRoundsHalfEven {0} km/year, {1} months -> {2}")
    @CsvSource({"10000,1,833", "10000,2,1667", "10000,5,4167", "15000,8,10000", "25000,1,2083", "20000,7,11667",
            "50000,3,12500"})
    void allowanceRoundsHalfEven(int kmPerYear, int months, int allowance) {
        // returned on the start date plus (months - 1) months and 1 day => exactly `months` months of use
        LocalDate start = d("2027-01-01");
        LocalDate ret = start.plusMonths(months - 1).plusDays(1);
        var c = FinalCharge.compute(start, ret, kmPerYear, 0, 0, 0, 0, start.plusMonths(48), new BigDecimal("316.67"));
        assertThat(c.monthsOfUse()).isEqualTo(months);
        assertThat(c.kmAllowance()).isEqualTo(allowance);
    }

    @Test
    void belowTheAllowance() {
        var c = of("2027-01-01", "2027-05-20", 10000, 0, 1000);
        assertThat(c.kmExcess()).isZero();
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void workedExample() {
        var c = of("2027-01-01", "2027-08-15", 15000, 12, 11262);
        assertThat(c.monthsOfUse()).isEqualTo(8);
        assertThat(c.kmAllowance()).isEqualTo(10000);
        assertThat(c.kmDriven()).isEqualTo(11250);
        assertThat(c.kmExcess()).isEqualTo(1250);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("187.50"));
    }

    @Test
    void allowanceWithAFraction() {
        var c = of("2027-01-01", "2027-05-20", 10000, 0, 4200);
        assertThat(c.monthsOfUse()).isEqualTo(5);
        assertThat(c.kmAllowance()).isEqualTo(4167);
        assertThat(c.kmExcess()).isEqualTo(33);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("4.95"));
    }

    @Test
    void exactlyAtTheAllowance() {
        var c = of("2027-01-01", "2027-02-01", 10000, 0, 833);
        assertThat(c.kmAllowance()).isEqualTo(833);
        assertThat(c.kmExcess()).isZero();
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void oneKmOver() {
        var c = of("2027-01-01", "2027-02-01", 10000, 0, 834);
        assertThat(c.kmExcess()).isEqualTo(1);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.15"));
    }

    @Test
    void theRateIsOneConstant() { assertThat(FinalCharge.RATE_PER_KM).isEqualByComparingTo("0.15"); }

    // ---- Rent for a late return ----

    static FinalCharge.Charge late(String contractEnd, String ret, String monthlyPayment) {
        return FinalCharge.compute(d("2027-01-01"), d(ret), 15000, 0, 0, 0, 0, d(contractEnd), new BigDecimal(monthlyPayment));
    }

    @Test
    void returnOnTheContractEnd() {
        var c = late("2031-01-01", "2031-01-01", "316.67");
        assertThat(c.daysLate()).isZero();
        assertThat(c.lateReturnCharge()).isNull();
    }

    @Test
    void earlyReturn() {
        var c = late("2031-01-01", "2027-08-15", "316.67");
        assertThat(c.daysLate()).isZero();
        assertThat(c.lateReturnCharge()).isNull();
    }

    @Test
    void oneDayLate() {
        var c = late("2031-01-01", "2031-01-02", "316.67");
        assertThat(c.daysLate()).isEqualTo(1);
        assertThat(c.lateReturnCharge()).isEqualTo(new BigDecimal("10.56"));
    }

    @Test
    void tenDaysLateUsesTheMonthlyPayment() {
        var c = late("2031-01-01", "2031-01-11", "316.67");
        assertThat(c.daysLate()).isEqualTo(10);
        assertThat(c.lateReturnCharge()).isEqualTo(new BigDecimal("105.56"));
    }

    @Test
    void severalMonthsLate() {
        var c = late("2031-01-01", "2031-03-10", "316.67");
        assertThat(c.daysLate()).isEqualTo(68);
        assertThat(c.lateReturnCharge()).isEqualTo(new BigDecimal("717.79"));
    }

    @Test
    void leapDayCounts() {
        var c = late("2028-02-28", "2028-03-01", "300.00");
        assertThat(c.daysLate()).isEqualTo(2);
        assertThat(c.lateReturnCharge()).isEqualTo(new BigDecimal("20.00"));
    }

    @Test
    void contractEndOnAClampedMonthEnd() {
        var c = late("2028-02-29", "2028-03-01", "316.67");
        assertThat(c.daysLate()).isEqualTo(1);
    }

    @Test
    void halfEvenRounding() {
        assertThat(late("2031-01-01", "2031-01-02", "300.15").lateReturnCharge()).isEqualTo(new BigDecimal("10.00")); // 10.005
        assertThat(late("2031-01-01", "2031-01-02", "300.45").lateReturnCharge()).isEqualTo(new BigDecimal("10.02")); // 10.015
    }

    @Test
    void rentThatRoundsToZero() {
        var c = late("2031-01-01", "2031-01-02", "0.01");
        assertThat(c.daysLate()).isEqualTo(1);
        assertThat(c.lateReturnCharge()).as("a real 0.00 line, not null").isEqualTo(new BigDecimal("0.00"));
    }

    // ---- Prior and billed km (add-vehicle-swap, specs swap-invoice and final-invoice) ----

    @Test
    void swapWorkedExample() {
        var c = of("2027-01-01", "2027-05-10", 15000, 12, 7512, 0, 0);
        assertThat(c.monthsOfUse()).isEqualTo(5);
        assertThat(c.kmAllowance()).isEqualTo(6250);
        assertThat(c.kmDriven()).isEqualTo(7500);
        assertThat(c.kmExcess()).isEqualTo(1250);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("187.50"));
    }

    @Test
    void swapExactlyAtTheAllowance() {
        var c = of("2027-01-01", "2027-05-10", 15000, 0, 6250, 0, 0);
        assertThat(c.kmDriven()).isEqualTo(6250);
        assertThat(c.kmExcess()).isZero();
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void swapOneKmOver() {
        var c = of("2027-01-01", "2027-05-10", 15000, 0, 6251, 0, 0);
        assertThat(c.kmExcess()).isEqualTo(1);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.15"));
    }

    @Test
    void earlierSwapAlreadyBilled() {
        var c = of("2027-01-01", "2027-08-15", 15000, 300, 4300, 7500, 1250);
        assertThat(c.monthsOfUse()).isEqualTo(8);
        assertThat(c.kmAllowance()).isEqualTo(10000);
        assertThat(c.kmDriven()).isEqualTo(11500);
        assertThat(c.kmExcess()).isEqualTo(250);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("37.50"));
    }

    @Test
    void drivingLessAfterABilledSwapRefundsNothing() {
        var c = of("2027-01-01", "2027-08-15", 15000, 300, 3300, 7500, 1250);
        assertThat(c.kmDriven()).isEqualTo(10500);
        assertThat(c.kmExcess()).isZero();
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void priorKmWithoutABilledSwapCountsAsDriven() {
        var c = of("2027-01-01", "2027-08-15", 15000, 300, 5300, 6000, 0);
        assertThat(c.kmDriven()).isEqualTo(11000);
        assertThat(c.kmExcess()).isEqualTo(1000);
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("150.00"));
    }

    @Test
    void billedKmEqualToTheExcessLeavesNothing() {
        var c = of("2027-01-01", "2027-08-15", 15000, 300, 4300, 7500, 1500);
        assertThat(c.kmExcess()).isZero();
        assertThat(c.excessCharge()).isEqualTo(new BigDecimal("0.00"));
    }

    // ---- FinalCharge.rent (design D8 of add-vehicle-buyout) ----
    // Assumed shape (task 4.2 may only rename types): static BigDecimal rent(LocalDate contractEnd, LocalDate date,
    // BigDecimal monthlyPayment), scale 2, half-even, once; null or 0.00 when the date is not after the contract end.
    // Called by reflection so a missing method fails the test, not the compilation of the module.

    static BigDecimal rent(String contractEnd, String date, String monthlyPayment) {
        Object r;
        try {
            r = FinalCharge.class.getDeclaredMethod("rent", LocalDate.class, LocalDate.class, BigDecimal.class)
                    .invoke(null, d(contractEnd), d(date), new BigDecimal(monthlyPayment));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("FinalCharge.rent(LocalDate contractEnd, LocalDate date, BigDecimal monthlyPayment) is missing: " + e);
        }
        if (r != null && !(r instanceof BigDecimal)) throw new AssertionError("rent must return a BigDecimal, got " + r.getClass());
        return (BigDecimal) r;
    }

    @Test
    void rentTenDaysLateUsesTheMonthlyPayment() {
        assertThat(rent("2031-01-01", "2031-01-11", "316.67")).isEqualTo(new BigDecimal("105.56")); // 105.5567
    }

    @Test
    void rentOneDayLate() {
        assertThat(rent("2031-01-01", "2031-01-02", "316.67")).isEqualTo(new BigDecimal("10.56"));
    }

    @Test
    void rentSeveralMonthsLate() {
        assertThat(rent("2031-01-01", "2031-03-10", "316.67")).isEqualTo(new BigDecimal("717.79"));
    }

    @Test
    void rentAcrossALeapDay() {
        assertThat(rent("2028-02-28", "2028-03-01", "300.00")).isEqualTo(new BigDecimal("20.00"));
    }

    @Test
    void rentRoundsHalfEvenOnce() {
        assertThat(rent("2031-01-01", "2031-01-02", "300.15")).isEqualTo(new BigDecimal("10.00")); // 10.005
        assertThat(rent("2031-01-01", "2031-01-02", "300.45")).isEqualTo(new BigDecimal("10.02")); // 10.015
    }

    @Test
    void buyoutRentThatRoundsToZero() {
        assertThat(rent("2031-01-01", "2031-01-02", "0.01")).isEqualByComparingTo("0.00");
    }

    @Test
    void noRentOnOrBeforeTheContractEnd() {
        for (String date : new String[] {"2031-01-01", "2030-12-10", "2027-08-15"}) {
            BigDecimal r = rent("2031-01-01", date, "316.67");
            assertThat(r == null || r.signum() == 0).as(date).isTrue();
        }
    }

    @Test
    void computeStillChargesTheSameRent() {
        var c = FinalCharge.compute(d("2027-01-01"), d("2031-01-11"), 15000, 0, 0, 0, 0, d("2031-01-01"), new BigDecimal("316.67"));
        assertThat(c.daysLate()).isEqualTo(10);
        assertThat(c.lateReturnCharge()).isEqualTo(rent("2031-01-01", "2031-01-11", "316.67")).isEqualTo(new BigDecimal("105.56"));
    }
}
