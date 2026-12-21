package lab.erp.billing.invoice;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Months of use, km allowance, excess-mileage charge (design D4, cumulative with swaps D5) and late-return rent (D7). Pure function, no I/O. */
public final class FinalCharge {

    public static final BigDecimal RATE_PER_KM = new BigDecimal("0.15");

    public static final BigDecimal PENALTY_RATE = new BigDecimal("0.03");

    public record Charge(int monthsOfUse, int kmAllowance, int kmDriven, int kmExcess, BigDecimal excessCharge,
            int daysLate, BigDecimal lateReturnCharge) {}

    private FinalCharge() {}

    /** Monthly x days / 30, rounded once; null when the date is not after the contract end (returns and buyouts alike). */
    public static BigDecimal rent(LocalDate contractEnd, LocalDate date, BigDecimal monthlyPayment) {
        long days = ChronoUnit.DAYS.between(contractEnd, date);
        return days <= 0 ? null
                : monthlyPayment.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(30), 2, RoundingMode.HALF_EVEN);
    }

    public static Charge compute(LocalDate start, LocalDate returnDate, int kmPerYear, int startKm, int odometerKm,
            int priorKm, int billedKm, LocalDate contractEnd, BigDecimal monthlyPayment) {
        // plusMonths clamps like the schedule; MONTHS.between alone says 0 for 01-31 to 02-28
        long whole = Math.max(0, ChronoUnit.MONTHS.between(start, returnDate));
        while (!start.plusMonths(whole + 1).isAfter(returnDate)) whole++;
        while (whole > 0 && start.plusMonths(whole).isAfter(returnDate)) whole--;
        long months = Math.max(1, whole + (start.plusMonths(whole).isBefore(returnDate) ? 1 : 0));
        int allowance = BigDecimal.valueOf(kmPerYear).multiply(BigDecimal.valueOf(months))
                .divide(BigDecimal.valueOf(12), MathContext.DECIMAL128).setScale(0, RoundingMode.HALF_EVEN).intValueExact();
        // cumulative over the lease; km billed at earlier swaps are deducted, never refunded (design D5)
        int driven = priorKm + odometerKm - startKm;
        int excess = Math.max(0, driven - allowance - billedKm);
        BigDecimal charge = BigDecimal.valueOf(excess).multiply(RATE_PER_KM).setScale(2, RoundingMode.HALF_EVEN);
        // both dates are Berlin calendar dates; rent = monthly x days / 30, rounded once (design D7)
        int daysLate = Math.toIntExact(Math.max(0, ChronoUnit.DAYS.between(contractEnd, returnDate)));
        BigDecimal rent = rent(contractEnd, returnDate, monthlyPayment);
        return new Charge(Math.toIntExact(months), allowance, driven, excess, charge, daysLate, rent);
    }
}
