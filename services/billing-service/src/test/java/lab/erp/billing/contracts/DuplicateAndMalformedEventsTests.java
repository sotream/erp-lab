package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DuplicateAndMalformedEventsTests extends ContractEventsTestBase {

    private Answer body(UUID id, int rows) {
        return Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Dup Leasing GmbH", ContractStub.simpleRows(rows)));
    }

    @Test
    void sameEventTwice() {
        UUID id = UUID.randomUUID();
        STUB.always(id, body(id, 3));
        UUID eventId = UUID.randomUUID();
        send("ContractSigned", eventId, id);
        send("ContractSigned", eventId, id);
        barrier();

        assertThat(invoiceCount(id)).isEqualTo(3);
        assertThat(STUB.readsOf(id)).isEqualTo(1);
    }

    @Test
    void secondSignedEventForTheSameContract() {
        UUID id = UUID.randomUUID();
        STUB.always(id, body(id, 3));
        signed(id);
        awaitInvoices(id, 3);
        var before = invoices(id);

        Sent second = signed(id);
        barrier();

        assertThat(processed(second.eventId())).isTrue();
        assertThat(invoices(id)).isEqualTo(before);
    }

    @Test
    void malformedEvent() {
        UUID contract = UUID.randomUUID(), good = UUID.randomUUID();
        STUB.always(good, body(good, 2));
        String m = "MARKER" + UUID.randomUUID().toString().substring(0, 8);
        List<String> bad = List.of(
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"Unknown" + m + "\",\"contractId\":\"" + contract + "\"}",
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractSigned\",\"contractId\":\"not-a-uuid-" + m + "\"}",
                "{this is not json " + m,
                "{\"type\":\"ContractSigned\",\"contractId\":\"" + contract + "\",\"note\":\"" + m + "\"}",
                "{\"tenantId\":\"acme\",\"eventId\":\"not-a-uuid-" + m + "\",\"type\":\"ContractSigned\",\"contractId\":\"" + contract + "\"}",
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractSigned\",\"note\":\"" + m + "\"}",
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractReturned\",\"contractId\":\"" + contract + "\",\"note\":\"" + m + "\"}",
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractVehicleSwapped\",\"contractId\":\"" + contract + "\",\"note\":\"" + m + "\"}",
                "{\"tenantId\":\"acme\",\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"ContractVehicleSwapped\",\"contractId\":\"" + contract + "\",\"swapId\":\"not-a-uuid-" + m + "\"}");
        List<Long> offsets = bad.stream().map(v -> sendRaw(contract.toString(), v)).toList();
        signed(good);
        awaitInvoices(good, 2);

        assertThat(invoiceCount(contract)).isZero();
        assertThat(STUB.readsOf(contract)).isZero();
        assertThat(log.all()).doesNotContain(m);
        for (long offset : offsets) {
            java.util.regex.Pattern pos = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(TOPIC + "-0@" + offset) + "(?!\\d)");
            assertThat(log.messages()).as("log line for offset " + offset).anyMatch(l -> pos.matcher(l).find());
        }
    }
}
