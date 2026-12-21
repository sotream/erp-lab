package lab.erp.contract.contract;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Terms, price and down payment come from the approved application, so they are not accepted here. */
record PrepareRequest(
        @NotNull UUID applicationId,
        @NotNull @DecimalMin("0") @DecimalMax("50") @Digits(integer = 2, fraction = 0) BigDecimal residualPercent,
        @NotNull @Min(10000) @Max(50000) Integer kmPerYear,
        LocalDate startDate) {}
