package lab.erp.billing.invoice;

import static java.math.RoundingMode.HALF_EVEN;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Design D7: the late fee lines still missing on {@code businessDate}. A day is charged the morning after it. */
final class LateFees {

    enum Kind { ONE_OFF, DAILY }

    record Payment(LocalDate paidOn, BigDecimal amount) {}

    record Line(LocalDate feeDate, Kind kind, BigDecimal amount) {}

    private static final BigDecimal ONE_OFF = new BigDecimal("10.00");
    private static final BigDecimal DAILY_RATE = new BigDecimal("0.0005");
    private static final BigDecimal CAP_RATE = new BigDecimal("0.10");

    private LateFees() {}

    static List<Line> newLines(BigDecimal amount, LocalDate dueDate, List<Payment> payments, List<Line> existing,
            LocalDate businessDate) {
        BigDecimal room = amount.multiply(CAP_RATE).setScale(2, HALF_EVEN);
        LocalDate lastDaily = dueDate;
        boolean hasOneOff = false;
        for (Line l : existing) {
            room = room.subtract(l.amount());
            if (l.kind() == Kind.ONE_OFF) hasOneOff = true;
            else if (l.feeDate().isAfter(lastDaily)) lastDaily = l.feeDate();
        }
        List<Line> out = new ArrayList<>();
        if (!hasOneOff && businessDate.isAfter(dueDate)) {
            BigDecimal fee = ONE_OFF.min(room);
            if (fee.signum() > 0) {
                out.add(new Line(dueDate.plusDays(1), Kind.ONE_OFF, fee));
                room = room.subtract(fee);
            }
        }
        for (LocalDate d = lastDaily.plusDays(1); d.isBefore(businessDate) && room.signum() > 0; d = d.plusDays(1)) {
            LocalDate day = d;
            BigDecimal base = amount.subtract(payments.stream().filter(p -> p.paidOn().isBefore(day))
                    .map(Payment::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
            if (base.signum() <= 0) break; // payments only grow
            BigDecimal fee = base.multiply(DAILY_RATE).setScale(2, HALF_EVEN).min(room);
            if (fee.signum() > 0) {
                out.add(new Line(day, Kind.DAILY, fee));
                room = room.subtract(fee);
            }
        }
        return out;
    }
}
