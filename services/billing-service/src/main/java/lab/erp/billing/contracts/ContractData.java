package lab.erp.billing.contracts;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The part of a contract that billing keeps; only built from a body that passed the check. */
record ContractData(String status, UUID customerId, String customerName, List<Row> schedule, UUID returnId,
        UUID vehicleId, LocalDate startDate, Integer kmPerYear, BigDecimal monthlyPayment, List<UUID> swapIds,
        BigDecimal residualValue, BigDecimal listPrice, LocalDate buyoutDate) {

    record Row(int number, LocalDate dueDate, BigDecimal payment, BigDecimal principal) {}
}
