package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static lab.erp.billing.contracts.ContractStub.Row;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InvoicesFromSignedContractTests extends ContractEventsTestBase {

    @Test
    void signedContractBecomesInvoices() {
        UUID id = UUID.randomUUID(), customer = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "SIGNED", customer, "Alpha Leasing GmbH", ContractStub.workedExampleRows())));
        signed(id);
        awaitInvoices(id, 48);

        assertThat(count(id, "SCHEDULED")).isEqualTo(48);
        var first = invoice(id, 1);
        assertThat(first.get("installments")).isEqualTo(48);
        assertThat((BigDecimal) first.get("amount")).isEqualByComparingTo("316.67");
        assertThat(first.get("due_date").toString()).isEqualTo("2027-02-01");
        assertThat(first.get("issue_date").toString()).isEqualTo("2027-01-18");
        assertThat((BigDecimal) first.get("late_fees")).isEqualByComparingTo("0.00");
        assertThat((BigDecimal) first.get("paid")).isEqualByComparingTo("0.00");
        assertThat(first.get("customer_id")).isEqualTo(customer);
        assertThat(first.get("customer_name")).isEqualTo("Alpha Leasing GmbH");
        var last = invoice(id, 48);
        assertThat((BigDecimal) last.get("amount")).isEqualByComparingTo("316.75");
        assertThat(last.get("due_date").toString()).isEqualTo("2031-01-01");
    }

    @Test
    void downPaymentAndResidualValueAreNotInvoiced() {
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Beta GmbH", ContractStub.workedExampleRows())));
        signed(id);
        awaitInvoices(id, 48);

        BigDecimal total = jdbc.queryForObject("select sum(amount) from invoice where contract_id = ?", BigDecimal.class, id);
        assertThat(total).isEqualByComparingTo("15200.24");
        assertThat(jdbc.queryForObject("select count(*) from invoice where contract_id = ? and amount in (4800.00, 7200.00)",
                Integer.class, id)).isZero();
    }

    @Test
    void issueDateAcrossAMonthBoundary() {
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Gamma GmbH",
                List.of(new Row(1, "2027-03-10", "100.00"), new Row(2, "2028-02-29", "100.00")))));
        signed(id);
        awaitInvoices(id, 2);

        assertThat(invoice(id, 1).get("issue_date").toString()).isEqualTo("2027-02-24");
        assertThat(invoice(id, 2).get("issue_date").toString()).isEqualTo("2028-02-15");
    }

    @Test
    void contractStartingOnAMonthEnd() {
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Delta GmbH",
                List.of(new Row(1, "2027-02-28", "100.00"), new Row(2, "2027-03-31", "100.00")))));
        signed(id);
        awaitInvoices(id, 2);

        assertThat(invoice(id, 1).get("due_date").toString()).isEqualTo("2027-02-28");
        assertThat(invoice(id, 1).get("issue_date").toString()).isEqualTo("2027-02-14");
    }

    @Test
    void contractCancelledBeforeTheScheduleWasRead() {
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "CANCELLED", UUID.randomUUID(), "Epsilon GmbH", ContractStub.simpleRows(3))));
        Sent s = signed(id);
        barrier();

        assertThat(processed(s.eventId())).isTrue();
        assertThat(invoiceCount(id)).isZero();
        assertThat(STUB.readsOf(id)).isEqualTo(1);
    }

    @Test
    void signedContractReadWhileBuyingOut() {
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "BUYING_OUT", UUID.randomUUID(), "Late Signed GmbH", ContractStub.workedExampleRows())));
        signed(id);
        awaitInvoices(id, 48);

        assertThat(count(id, "SCHEDULED")).isEqualTo(48);
        assertThat((BigDecimal) invoice(id, 48).get("amount")).isEqualByComparingTo("316.75");
    }
}
