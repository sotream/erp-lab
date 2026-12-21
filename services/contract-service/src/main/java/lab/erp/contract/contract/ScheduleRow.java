package lab.erp.contract.contract;

import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.time.LocalDate;

@Embeddable
record ScheduleRow(int number, LocalDate dueDate, BigDecimal payment, BigDecimal interest, BigDecimal principal,
                   BigDecimal balance) {}
