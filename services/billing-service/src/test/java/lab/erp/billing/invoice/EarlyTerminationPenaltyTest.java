package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/**
 * The numbers of design D3. The payoff function's name is not fixed by the design ("{@code FinalCharge} or a sibling
 * pure function"), so this test pins what is fixed: the constant {@code FinalCharge.PENALTY_RATE = 0.03} (read by
 * reflection, so the file compiles before it exists) and the rounding rule of the spec, penalty = principal x rate
 * rounded once half-even. The same numbers run through the real handler in {@code FinalInvoiceTests}.
 */
class EarlyTerminationPenaltyTest {

    static BigDecimal rate() {
        try {
            return (BigDecimal) FinalCharge.class.getDeclaredField("PENALTY_RATE").get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("FinalCharge.PENALTY_RATE (BigDecimal 0.03, like RATE_PER_KM) is missing", e);
        }
    }

    @Test
    void theRateIsThreePercent() { assertThat(rate()).isEqualByComparingTo("0.03"); }

    @ParameterizedTest(name = "penaltyOf {0} is {1}, the early part {2}")
    @CsvSource({"12000.00,360.00,12360.00", "10420.98,312.63,10733.61", "10190.95,305.73,10496.68", "279.97,8.40,288.37",
            "1000.50,30.02,1030.52", "1001.50,30.04,1031.54", "0.00,0.00,0.00"})
    void penaltyRoundsOnceHalfEven(String principal, String penalty, String part) {
        BigDecimal p = new BigDecimal(principal);
        BigDecimal got = p.multiply(rate()).setScale(2, RoundingMode.HALF_EVEN);
        assertThat(got).isEqualByComparingTo(penalty);
        assertThat(p.add(got)).isEqualByComparingTo(part);
    }
}
