package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static lab.erp.billing.contracts.ContractStub.Row;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ContractReadCheckTests extends ContractEventsTestBase {

    static final String NAME = "Check Leasing GmbH";

    private void assertSkipped(UUID id, String body) {
        STUB.always(id, Answer.ok(body));
        Sent s = signed(id);
        barrier(); // the next event is handled

        assertThat(processed(s.eventId())).isTrue();
        assertThat(invoiceCount(id)).isZero();
        assertThat(STUB.readsOf(id)).isEqualTo(1);
    }

    @Test
    void emptyScheduleIsSkipped() {
        UUID id = UUID.randomUUID();
        assertSkipped(id, ContractStub.contract(id, "SIGNED", UUID.randomUUID(), NAME, List.of()));
    }

    static Stream<Arguments> badAnswers() {
        Function<List<Row>, List<Row>> same = r -> r;
        List<Row> many = new ArrayList<>();
        for (int i = 1; i <= 121; i++) many.add(new Row(i, "2027-02-01", "100.00"));
        return Stream.of(
                Arguments.of("payment 0.00", "SIGNED", NAME, true, List.of(new Row(1, "2027-02-01", "0.00"))),
                Arguments.of("payment negative", "SIGNED", NAME, true, List.of(new Row(1, "2027-02-01", "-5.00"))),
                Arguments.of("payment with 3 decimals", "SIGNED", NAME, true, List.of(new Row(1, "2027-02-01", "100.005"))),
                Arguments.of("row without due date", "SIGNED", NAME, true, List.of(new Row(1, null, "100.00"))),
                Arguments.of("missing status", null, NAME, true, List.of(new Row(1, "2027-02-01", "100.00"))),
                Arguments.of("unknown status", "ACTIVE", NAME, true, List.of(new Row(1, "2027-02-01", "100.00"))),
                Arguments.of("customer name of 300 characters", "SIGNED", "n".repeat(300), true, List.of(new Row(1, "2027-02-01", "100.00"))),
                Arguments.of("empty customer name", "SIGNED", "", true, List.of(new Row(1, "2027-02-01", "100.00"))),
                Arguments.of("missing customer name", "SIGNED", null, true, List.of(new Row(1, "2027-02-01", "100.00"))),
                Arguments.of("missing customer id", "SIGNED", NAME, false, List.of(new Row(1, "2027-02-01", "100.00"))),
                Arguments.of("duplicate row numbers", "SIGNED", NAME, true,
                        List.of(new Row(1, "2027-02-01", "100.00"), new Row(1, "2027-03-01", "100.00"))),
                Arguments.of("schedule numbers 0,1,2", "SIGNED", NAME, true,
                        List.of(new Row(0, "2027-01-01", "100.00"), new Row(1, "2027-02-01", "100.00"), new Row(2, "2027-03-01", "100.00"))),
                Arguments.of("schedule numbers 1,3 with a gap", "SIGNED", NAME, true,
                        List.of(new Row(1, "2027-02-01", "100.00"), new Row(3, "2027-03-01", "100.00"))),
                Arguments.of("due date before the previous row's", "SIGNED", NAME, true,
                        List.of(new Row(1, "2027-03-01", "100.00"), new Row(2, "2027-02-01", "100.00"))),
                Arguments.of("payment 1e30", "SIGNED", NAME, true, List.of(new Row(1, "2027-02-01", "1e30"))),
                Arguments.of("payment 1E+2", "SIGNED", NAME, true, List.of(new Row(1, "2027-02-01", "1E+2"))),
                Arguments.of("payment 100.000", "SIGNED", NAME, true, List.of(new Row(1, "2027-02-01", "100.000"))),
                Arguments.of("payment of 18 integer digits", "SIGNED", NAME, true,
                        List.of(new Row(1, "2027-02-01", "100000000000000000.00"))),
                Arguments.of("due date before 1970", "SIGNED", NAME, true, List.of(new Row(1, "1969-12-31", "100.00"))),
                Arguments.of("due date after 2200", "SIGNED", NAME, true, List.of(new Row(1, "2201-01-01", "100.00"))),
                Arguments.of("121 rows", "SIGNED", NAME, true, many));
    }

    @ParameterizedTest(name = "200 with bad rows: {0}")
    @MethodSource("badAnswers")
    void badAnswerIsSkipped(String label, String status, String name, boolean withCustomer, List<Row> rows) {
        UUID id = UUID.randomUUID();
        assertSkipped(id, ContractStub.contract(id, status, withCustomer ? UUID.randomUUID() : null, name, rows));
    }

    @Test
    void paymentAsJsonNumberIsSkipped() {
        UUID id = UUID.randomUUID();
        String body = ContractStub.contract(id, "SIGNED", UUID.randomUUID(), NAME, List.of(new Row(1, "2027-02-01", "100.00")))
                .replace("\"payment\":\"100.00\"", "\"payment\":100.00");
        assertThat(body).contains("\"payment\":100.00");
        assertSkipped(id, body);
    }

    @Test
    void customerNameWithNulCharacterIsSkipped() {
        UUID id = UUID.randomUUID();
        assertSkipped(id, ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Evil\\u0000Name",
                List.of(new Row(1, "2027-02-01", "100.00"))));
    }

    @Test
    void bodyOverOneMegabyteIsSkipped() {
        UUID id = UUID.randomUUID();
        String valid = ContractStub.contract(id, "SIGNED", UUID.randomUUID(), NAME, List.of(new Row(1, "2027-02-01", "100.00")));
        assertSkipped(id, valid + " ".repeat(1_000_001));
    }

    @Test
    void whatASkipLogs() {
        UUID unknown = UUID.randomUUID(), badCheck = UUID.randomUUID(), customer = UUID.randomUUID();
        String secretName = "Zeta Secretname GmbH";
        STUB.always(unknown, Answer.notFoundProblem());
        STUB.always(badCheck, Answer.ok(ContractStub.contract(badCheck, "SIGNED", customer, secretName,
                List.of(new Row(1, "2027-02-01", "123.45"), new Row(2, null, "123.45")))));
        Sent s1 = signed(unknown);
        Sent s2 = signed(badCheck);
        barrier();

        for (var c : List.of(java.util.Map.entry(unknown, s1), java.util.Map.entry(badCheck, s2))) {
            String line = log.messages().stream().filter(m -> m.contains(c.getKey().toString())).findFirst().orElseThrow();
            assertThat(line).contains(TOPIC).contains(String.valueOf(c.getValue().offset()));
        }
        String all = log.all();
        assertThat(all).doesNotContain(s1.eventId().toString()).doesNotContain(s2.eventId().toString())
                .doesNotContain(customer.toString()).doesNotContain(secretName)
                .doesNotContain("123.45").doesNotContain("\"schedule\"").doesNotContain("\"eventId\"");
    }
}
