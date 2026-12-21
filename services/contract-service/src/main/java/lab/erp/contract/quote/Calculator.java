package lab.erp.contract.quote;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Lease maths: annuity down to the residual value. Pure BigDecimal, no double. See ADR 0006. */
public final class Calculator {

    private static final MathContext MC = MathContext.DECIMAL128;

    private Calculator() {}

    public record Row(
            int number,
            LocalDate dueDate,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal payment,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal interest,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal principal,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal balance) {}

    public record Quote(
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal residualValue,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal monthlyPayment,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalPayments,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalInterest,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal annualRate,
            List<Row> schedule) {}

    public static Quote quote(BigDecimal listPrice, BigDecimal downPayment, int termMonths, int residualPercent,
                              BigDecimal annualRate, LocalDate startDate) {
        BigDecimal residual = listPrice.multiply(BigDecimal.valueOf(residualPercent), MC)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        BigDecimal financed = listPrice.subtract(downPayment);
        BigDecimal r = annualRate.divide(BigDecimal.valueOf(12), MC);
        BigDecimal payment;
        if (r.signum() == 0) {
            payment = financed.subtract(residual).divide(BigDecimal.valueOf(termMonths), 2, RoundingMode.HALF_UP);
        } else {
            BigDecimal f = BigDecimal.ONE.add(r).pow(termMonths, MC);
            payment = financed.subtract(residual.divide(f, MC)).multiply(r, MC)
                    .divide(BigDecimal.ONE.subtract(BigDecimal.ONE.divide(f, MC)), MC)
                    .setScale(2, RoundingMode.HALF_UP);
        }

        List<Row> rows = new ArrayList<>(termMonths);
        BigDecimal balance = financed;
        BigDecimal totalPayments = BigDecimal.ZERO;
        BigDecimal totalInterest = BigDecimal.ZERO;
        for (int i = 1; i <= termMonths; i++) {
            BigDecimal interest = balance.multiply(r, MC).setScale(2, RoundingMode.HALF_UP);
            BigDecimal principal = i == termMonths ? balance.subtract(residual) : payment.subtract(interest);
            BigDecimal paid = i == termMonths ? principal.add(interest) : payment;
            balance = balance.subtract(principal);
            rows.add(new Row(i, startDate.plusMonths(i), paid, interest, principal, balance));
            totalPayments = totalPayments.add(paid);
            totalInterest = totalInterest.add(interest);
        }
        return new Quote(residual, payment, totalPayments, totalInterest, annualRate.setScale(4), rows);
    }
}
