package lab.erp.contract.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Annual interest rate as a fraction: 0 <= rate < 1, at most four decimals. The context fails otherwise. */
@Validated
@ConfigurationProperties("erp.contracts")
public record ContractsProperties(
        @NotNull @DecimalMin("0") @DecimalMax(value = "1", inclusive = false) BigDecimal annualRate) {

    /** Normalised to scale 4 once (0.059000 becomes 0.0590); a rate with more than 4 decimals stays and fails below. */
    public ContractsProperties {
        if (annualRate != null) {
            BigDecimal t = annualRate.stripTrailingZeros();
            annualRate = t.scale() <= 4 ? t.setScale(4) : t;
        }
    }

    @AssertTrue(message = "annual-rate must have at most 4 decimals")
    boolean isAnnualRateScaleValid() {
        return annualRate == null || annualRate.stripTrailingZeros().scale() <= 4;
    }
}
