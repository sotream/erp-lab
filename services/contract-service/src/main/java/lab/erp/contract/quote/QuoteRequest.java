package lab.erp.contract.quote;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

public record QuoteRequest(
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 10, fraction = 2) BigDecimal listPrice,
        @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal downPayment,
        @NotNull @Min(12) @Max(60) Integer termMonths,
        @NotNull @DecimalMin("0") @DecimalMax("50") @Digits(integer = 2, fraction = 0) BigDecimal residualPercent,
        @NotNull @Min(10000) @Max(50000) Integer kmPerYear,
        LocalDate startDate) {}
