package lab.erp.billing.contracts;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ContractCancelledTests extends ContractEventsTestBase {

    @Test
    void cancelBeforeTheStart() {
        UUID id = UUID.randomUUID();
        STUB.always(id, ContractStub.Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Cancel GmbH",
                ContractStub.workedExampleRows())));
        signed(id);
        awaitInvoices(id, 48);
        assertThat(count(id, "SCHEDULED")).isEqualTo(48);

        cancelled(id);
        barrier();

        assertThat(count(id, "VOID")).isEqualTo(48);
    }

    @Test
    void cancelAfterAnInvoiceWasIssued() {
        UUID id = seedSigned(4);
        jdbc.update("update invoice set status = 'ISSUED', issued_on = date '2027-01-18' where contract_id = ? and installment = 1", id);

        cancelled(id);
        barrier();

        assertThat(invoice(id, 1).get("status")).isEqualTo("ISSUED");
        assertThat(count(id, "VOID")).isEqualTo(3);
    }

    @Test
    void cancelLeavesOverdueAndPaidInvoicesUnchanged() {
        UUID id = seedSigned(4);
        jdbc.update("update invoice set status = 'OVERDUE', issued_on = date '2027-01-18', late_fees = 10.00 where contract_id = ? and installment = 1", id);
        jdbc.update("update invoice set status = 'PAID', issued_on = date '2027-01-18', paid = amount where contract_id = ? and installment = 2", id);

        cancelled(id);
        barrier();

        assertThat(invoice(id, 1).get("status")).isEqualTo("OVERDUE");
        assertThat((BigDecimal) invoice(id, 1).get("late_fees")).isEqualByComparingTo("10.00");
        assertThat(invoice(id, 2).get("status")).isEqualTo("PAID");
        assertThat(count(id, "VOID")).isEqualTo(2);
    }

    @Test
    void cancelForAnUnknownContractOrTwice() {
        UUID unknown = UUID.randomUUID();
        Sent s1 = cancelled(unknown);
        UUID id = seedSigned(3);
        cancelled(id);
        barrier();
        assertThat(count(id, "VOID")).isEqualTo(3);
        var before = invoices(id);

        Sent again = cancelled(id);
        barrier();

        assertThat(processed(s1.eventId())).isTrue();
        assertThat(processed(again.eventId())).isTrue();
        assertThat(invoiceCount(unknown)).isZero();
        assertThat(invoices(id)).isEqualTo(before);
    }
}
