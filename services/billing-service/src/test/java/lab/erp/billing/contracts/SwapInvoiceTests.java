package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static lab.erp.billing.contracts.ContractStub.Damage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lab.erp.billing.SettableClockConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Spec {@code swap-invoice} and the swap part of {@code billing} "Duplicate and malformed contract events", through
 * Kafka: {@code ContractVehicleSwapped {eventId, type, occurredAt, contractId, swapId}} on contract.contract-events, the
 * contract ({@code swaps[{swapId, ...}]}, terms) and the swap ({@code GET /api/fleet/swaps/{id}}) from {@link ContractStub}.
 * Results are read from the {@code invoice} table ({@code kind = 'SWAP'}, swap_id, swap_date, months_of_use, km_per_year,
 * km_allowance, km_driven (lease km), km_excess, km_excess_billed, excess_charge) and {@code invoice_damage}. Earlier swap
 * invoices are seeded by SQL. Today is moved with the settable clock (Berlin = UTC + 2 in summer).
 */
class SwapInvoiceTests extends ContractEventsTestBase {

    static final Duration WAIT = Duration.ofSeconds(5);
    static final String NAME = "Swap Leasing GmbH";
    static final List<Damage> DENT = List.of(new Damage("Dented door", "420.00"));

    Instant clockAtStart;

    @BeforeEach
    void rememberClock() { clockAtStart = SettableClockConfig.CLOCK.instant(); }

    @AfterEach
    void restoreClock() { today(clockAtStart); }

    static void today(Instant t) { SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), t)); }

    /** Berlin noon of the given date. */
    static void today(String date) { today(Instant.parse(date + "T10:00:00Z")); }

    // ---- scenario setup ----

    record Lease(UUID contract, UUID customer) {}

    record Swap(Lease lease, UUID id) {}

    /** The worked-example contract (15000 km/year, start 2027-01-01) in the given status, listing the given swap ids. */
    Lease contract(String status, Integer kmPerYear, String startDate, UUID... swapIds) {
        Lease l = new Lease(UUID.randomUUID(), UUID.randomUUID());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractWithSwaps(l.contract(), status, l.customer(), NAME, startDate,
                kmPerYear, ContractStub.workedExampleRows(), swapIds)));
        return l;
    }

    /** A swap of the contract as Fleet answers it; nothing sent yet. */
    Swap swap(Lease l, String date, int startKm, int odometer, String priorKmJson, List<Damage> damages) {
        UUID id = UUID.randomUUID();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractWithSwaps(l.contract(), "SIGNED", l.customer(), NAME, "2027-01-01",
                15000, ContractStub.workedExampleRows(), id)));
        STUB.alwaysSwap(id, Answer.ok(ContractStub.fleetSwap(id, l.contract(), date, startKm, odometer, priorKmJson, damages)));
        return new Swap(l, id);
    }

    /** The worked example: 12 to 7512 km (7500 km), prior 0, "Dented door" 420.00, on 2027-05-10. */
    Swap workedExample() {
        return swap(contract("SIGNED", 15000, "2027-01-01"), "2027-05-10", 12, 7512, "0", DENT);
    }

    /** A swap that drove {@code km} km in the lease (start km 0, prior 0) on 2027-05-10, no damages. */
    Swap swapOf(int km, List<Damage> damages) {
        return swap(contract("SIGNED", 15000, "2027-01-01"), "2027-05-10", 0, km, "0", damages);
    }

    Sent swapped(Swap s) { return swapped(s, UUID.randomUUID()); }

    Sent swapped(Swap s, UUID eventId) {
        String json = event("ContractVehicleSwapped", eventId, s.lease().contract());
        json = json.substring(0, json.length() - 1) + ",\"swapId\":\"" + s.id() + "\"}";
        return new Sent(eventId, sendRaw(s.lease().contract().toString(), json));
    }

    /** An earlier SWAP invoice by SQL: 187.50 for {@code kmExcess} km (0.15 each, no damages). */
    UUID seedSwapInvoice(UUID contract, UUID customer, int kmExcess, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, status, "
                + "issued_on, created_at, version, swap_id, swap_date, months_of_use, km_per_year, km_allowance, km_driven, "
                + "km_excess, km_excess_billed, excess_charge) values (?, ?, ?, ?, 'SWAP', date '2027-05-10', date '2027-05-24', ?, ?, "
                + "date '2027-05-10', now(), 0, ?, date '2027-05-10', 5, 15000, 6250, ?, ?, 0, ?)",
                id, contract, customer, NAME, new BigDecimal(kmExcess).multiply(new BigDecimal("0.15")).setScale(2), status,
                UUID.randomUUID(), 6250 + kmExcess, kmExcess, new BigDecimal(kmExcess).multiply(new BigDecimal("0.15")).setScale(2));
        return id;
    }

    // ---- reading ----

    int swapCount(UUID contract) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'SWAP' and swap_id is not null",
                Integer.class, contract);
    }

    /** The invoice of one swap; fails the test when it does not appear within the wait. */
    Map<String, Object> awaitSwapInvoice(UUID swapId) {
        await().atMost(WAIT).until(() -> jdbc.queryForObject("select count(*) from invoice where swap_id = ?", Integer.class, swapId) == 1);
        return jdbc.queryForMap("select * from invoice where swap_id = ?", swapId);
    }

    int swapInvoicesOf(UUID swapId) {
        return jdbc.queryForObject("select count(*) from invoice where swap_id = ?", Integer.class, swapId);
    }

    List<String> damagesOf(Object invoiceId) {
        return jdbc.queryForList("select description, amount from invoice_damage where invoice_id = ? order by position", invoiceId)
                .stream().map(r -> r.get("description") + " " + ((BigDecimal) r.get("amount")).toPlainString()).toList();
    }

    static LocalDate date(Object o) { return ((java.sql.Date) o).toLocalDate(); }

    static BigDecimal money(Object o) { return (BigDecimal) o; }

    /** The ERROR lines of this contract (ids only, spec "What a skip logs"). */
    List<String> errorsOf(UUID contract) { return log.errors().stream().filter(m -> m.contains(contract.toString())).toList(); }

    /** Pins the literal {@code topic-partition@offset} followed by a non-digit, never a loose number match. */
    static Pattern position(long offset) { return Pattern.compile(Pattern.quote(TOPIC + "-0@" + offset) + "(?!\\d)"); }

    /** The event is handled and skipped: processed, no swap invoice, one ERROR line of ids only at its position. */
    void assertSkipped(Swap s, Sent sent) {
        await().atMost(WAIT).until(() -> processed(sent.eventId()));
        assertThat(swapInvoicesOf(s.id())).isZero();
        var lines = errorsOf(s.lease().contract());
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).matches(l -> position(sent.offset()).matcher(l).find())
                .doesNotContain(sent.eventId().toString()).doesNotContain("eventId").doesNotContain("{").doesNotContain(NAME)
                .doesNotContain("Dented").doesNotContain("607.50").doesNotContain("420.00");
    }

    /** Sends a valid swap afterwards and waits for its invoice: the skipped event did not block the partition. */
    void assertNextEventIsHandled() {
        Swap next = workedExample();
        swapped(next);
        awaitSwapInvoice(next.id());
    }

    // ---- Swap invoice on a swap ----

    @Test
    void workedExampleBecomesASwapInvoice() {
        today("2027-05-10");
        Lease l = new Lease(UUID.randomUUID(), UUID.randomUUID());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractWithSwaps(l.contract(), "SIGNED", l.customer(), NAME, "2027-01-01",
                15000, ContractStub.workedExampleRows())));
        signed(l.contract());
        awaitInvoices(l.contract(), 48);
        var installmentsBefore = jdbc.queryForList("select * from invoice where contract_id = ? order by installment", l.contract());
        Swap s = swap(l, "2027-05-10", 12, 7512, "0", DENT);
        swapped(s);

        var inv = awaitSwapInvoice(s.id());
        assertThat(inv.get("kind")).isEqualTo("SWAP");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("607.50");
        assertThat(date(inv.get("issue_date"))).isEqualTo(LocalDate.parse("2027-05-10"));
        assertThat(date(inv.get("issued_on"))).isEqualTo(LocalDate.parse("2027-05-10"));
        assertThat(date(inv.get("due_date"))).isEqualTo(LocalDate.parse("2027-05-24"));
        assertThat(inv.get("status")).isEqualTo("ISSUED");
        assertThat(inv.get("customer_id")).isEqualTo(l.customer());
        assertThat(inv.get("customer_name")).isEqualTo(NAME);
        assertThat(inv.get("installment")).isNull();
        assertThat(inv.get("installments")).isNull();
        assertThat(inv.get("return_id")).isNull();
        assertThat(date(inv.get("swap_date"))).isEqualTo(LocalDate.parse("2027-05-10"));
        assertThat(inv.get("months_of_use")).isEqualTo(5);
        assertThat(inv.get("km_per_year")).isEqualTo(15000);
        assertThat(inv.get("km_allowance")).isEqualTo(6250);
        assertThat(inv.get("km_driven")).isEqualTo(7500);
        assertThat(inv.get("km_excess_billed")).as("always a number, 0 when none").isEqualTo(0);
        assertThat(inv.get("km_excess")).isEqualTo(1250);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("187.50");
        assertThat(damagesOf(inv.get("id"))).containsExactly("Dented door 420.00");
        assertThat(jdbc.queryForList("select * from invoice where contract_id = ? and kind = 'INSTALLMENT' order by installment",
                l.contract())).as("every installment unchanged").isEqualTo(installmentsBefore);
    }

    @Test
    void damagesOnly() {
        today("2027-05-10");
        Swap s = swapOf(1000, List.of(new Damage("Dented door", "120.00")));
        swapped(s);

        var inv = awaitSwapInvoice(s.id());
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("0.00");
        assertThat(inv.get("km_excess")).isEqualTo(0);
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("120.00");
    }

    @Test
    void exactlyAtTheAllowanceStoresNothing() {
        today("2027-05-10");
        Swap s = swapOf(6250, List.of());
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
        assertThat(swapCount(s.lease().contract())).isZero();
        assertThat(log.errors()).as("a zero amount is no error").noneMatch(m -> m.contains(s.lease().contract().toString()));
    }

    @Test
    void oneKmOver() {
        today("2027-05-10");
        Swap s = swapOf(6251, List.of());
        swapped(s);

        var inv = awaitSwapInvoice(s.id());
        assertThat(inv.get("km_excess")).isEqualTo(1);
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("0.15");
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("0.15");
    }

    @ParameterizedTest(name = "contractAlreadyReturningOrClosed {0}")
    @ValueSource(strings = {"RETURNING", "CLOSED"})
    void contractAlreadyReturningOrClosed(String status) {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), status, s.lease().customer(),
                NAME, "2027-01-01", 15000, ContractStub.workedExampleRows(), s.id())));
        swapped(s);

        var inv = awaitSwapInvoice(s.id());
        assertThat(inv.get("kind")).isEqualTo("SWAP");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("607.50");
        assertThat(inv.get("status")).isEqualTo("ISSUED");
    }

    @Test
    void swapOfABuyingOutContract() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), "BUYING_OUT", s.lease().customer(),
                NAME, "2027-01-01", 15000, ContractStub.workedExampleRows(), s.id())));
        swapped(s);

        var inv = awaitSwapInvoice(s.id());
        assertThat(inv.get("kind")).isEqualTo("SWAP");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("607.50");
        assertThat(inv.get("status")).isEqualTo("ISSUED");
        assertThat(errorsOf(s.lease().contract())).isEmpty();
    }

    @Test
    void secondEventForTheSameSwap() {
        today("2027-05-10");
        Swap s = workedExample();
        swapped(s);
        var before = awaitSwapInvoice(s.id());

        Sent second = swapped(s);
        await().atMost(WAIT).until(() -> processed(second.eventId()));

        assertThat(swapInvoicesOf(s.id())).isEqualTo(1);
        assertThat(jdbc.queryForMap("select * from invoice where swap_id = ?", s.id())).isEqualTo(before);
        assertThat(damagesOf(before.get("id"))).containsExactly("Dented door 420.00");
    }

    // ---- The amount: earlier swaps ----

    @Test
    void earlierSwapAlreadyBilled() {
        today("2027-08-15");
        Lease l = contract("SIGNED", 15000, "2027-01-01");
        UUID first = seedSwapInvoice(l.contract(), l.customer(), 1250, "ISSUED");
        UUID firstSwap = jdbc.queryForObject("select swap_id from invoice where id = ?", UUID.class, first);
        Swap s = swap(l, "2027-08-15", 300, 4300, "7500", List.of());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractWithSwaps(l.contract(), "SIGNED", l.customer(), NAME, "2027-01-01",
                15000, ContractStub.workedExampleRows(), firstSwap, s.id())));
        swapped(s);

        var inv = awaitSwapInvoice(s.id());
        assertThat(inv.get("months_of_use")).isEqualTo(8);
        assertThat(inv.get("km_allowance")).isEqualTo(10000);
        assertThat(inv.get("km_driven")).isEqualTo(11500);
        assertThat(inv.get("km_excess_billed")).isEqualTo(1250);
        assertThat(inv.get("km_excess")).isEqualTo(250);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("37.50");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("37.50");
    }

    @Test
    void drivingLessAfterABilledSwap() {
        today("2027-08-15");
        Lease l = contract("SIGNED", 15000, "2027-01-01");
        UUID first = seedSwapInvoice(l.contract(), l.customer(), 1250, "ISSUED");
        UUID firstSwap = jdbc.queryForObject("select swap_id from invoice where id = ?", UUID.class, first);
        Swap s = swap(l, "2027-08-15", 300, 3300, "7500", List.of()); // 10500 km in the lease
        STUB.always(l.contract(), Answer.ok(ContractStub.contractWithSwaps(l.contract(), "SIGNED", l.customer(), NAME, "2027-01-01",
                15000, ContractStub.workedExampleRows(), firstSwap, s.id())));
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
        assertThat(jdbc.queryForObject("select km_excess from invoice where id = ?", Integer.class, first)).isEqualTo(1250);
    }

    @Test
    void twoSwapsInABurst() {
        today("2027-08-15");
        Lease l = contract("SIGNED", 15000, "2027-01-01");
        Swap first = swap(l, "2027-05-10", 12, 7512, "0", DENT);
        Swap second = swap(l, "2027-08-15", 300, 4300, "7500", List.of());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractWithSwaps(l.contract(), "SIGNED", l.customer(), NAME, "2027-01-01",
                15000, ContractStub.workedExampleRows(), first.id(), second.id())));
        swapped(first);
        swapped(second);

        var one = awaitSwapInvoice(first.id());
        var two = awaitSwapInvoice(second.id());
        assertThat(one.get("km_excess_billed")).isEqualTo(0);
        assertThat(one.get("km_excess")).isEqualTo(1250);
        assertThat(two.get("km_excess_billed")).isEqualTo(1250);
        assertThat(two.get("km_excess")).isEqualTo(250);
        assertThat(money(two.get("amount"))).isEqualByComparingTo("37.50");
    }

    // ---- The swap read is checked ----

    @Test
    void swapNotFound() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.clear();
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), "SIGNED", s.lease().customer(),
                NAME, "2027-01-01", 15000, ContractStub.workedExampleRows(), s.id())));
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
        assertThat(STUB.swapReadsOf(s.id())).as("not retried").isEqualTo(1);
    }

    @Test
    void contractNotFound() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.always(s.lease().contract(), Answer.notFoundProblem());
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
        assertThat(STUB.readsOf(s.lease().contract())).as("not retried").isEqualTo(1);
    }

    @Test
    void swapOfAnotherContract() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.alwaysSwap(s.id(), Answer.ok(ContractStub.fleetSwap(s.id(), UUID.randomUUID(), "2027-05-10", 12, 7512, "0", DENT)));
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
    }

    @Test
    void contractDoesNotListTheSwapId() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), "SIGNED", s.lease().customer(),
                NAME, "2027-01-01", 15000, ContractStub.workedExampleRows(), UUID.randomUUID())));
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
    }

    @Test
    void contractWithoutAnySwaps() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), "SIGNED", s.lease().customer(),
                NAME, "2027-01-01", 15000, ContractStub.workedExampleRows())));
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
    }

    @ParameterizedTest(name = "contractNotUsable {0}")
    @ValueSource(strings = {"CANCELLED", "DRAFT", "kmPerYear", "startDate"})
    void contractNotUsable(String defect) {
        today("2027-05-10");
        Swap s = workedExample();
        String status = defect.equals("CANCELLED") || defect.equals("DRAFT") ? defect : "SIGNED";
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), status, s.lease().customer(),
                NAME, defect.equals("startDate") ? null : "2027-01-01", defect.equals("kmPerYear") ? null : 15000,
                ContractStub.workedExampleRows(), s.id())));
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
    }

    @ParameterizedTest(name = "badPriorKm {0}")
    @ValueSource(strings = {"-1", "2000001", "\"abc\""})
    void badPriorKm(String literal) {
        today("2027-05-10");
        Swap s = swap(contract("SIGNED", 15000, "2027-01-01"), "2027-05-10", 12, 7512, literal, DENT);
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
        assertThat(STUB.swapReadsOf(s.id())).as("not retried").isEqualTo(1);
    }

    @ParameterizedTest(name = "badSwapBody {0}")
    @ValueSource(strings = {"odometer below start km", "start km below zero", "odometer above 2000000", "eleven damage lines",
            "zero damage amount", "empty description", "exponent damage amount", "plus-signed damage amount"})
    void badSwapBody(String defect) {
        today("2027-05-10");
        List<Damage> damages = switch (defect) {
            case "eleven damage lines" -> java.util.Collections.nCopies(11, new Damage("Scratch", "10.00"));
            case "zero damage amount" -> List.of(new Damage("Scratch", "0.00"));
            case "empty description" -> List.of(new Damage("", "10.00"));
            case "exponent damage amount" -> List.of(new Damage("Scratch", "1E+3"));
            case "plus-signed damage amount" -> List.of(new Damage("Scratch", "+100.00"));
            default -> DENT;
        };
        int start = defect.equals("start km below zero") ? -5 : 12;
        int odometer = switch (defect) {
            case "odometer below start km" -> 5;
            case "odometer above 2000000" -> 2000001;
            default -> 7512;
        };
        Swap s = swap(contract("SIGNED", 15000, "2027-01-01"), "2027-05-10", start, odometer, "0", damages);
        Sent sent = swapped(s);
        assertNextEventIsHandled();

        assertThat(processed(sent.eventId())).isTrue();
        assertThat(swapInvoicesOf(s.id())).isZero();
    }

    @Test
    void fleetUnavailableThenBack() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.onSwap(s.id(), r -> r.attempt() <= 2 ? Answer.status(503)
                : Answer.ok(ContractStub.fleetSwap(s.id(), s.lease().contract(), "2027-05-10", 12, 7512, "0", DENT)));
        swapped(s);

        awaitSwapInvoice(s.id());
        barrier(WAIT);

        assertThat(STUB.swapReadsOf(s.id())).isEqualTo(3);
        assertThat(swapInvoicesOf(s.id())).isEqualTo(1);
    }

    @Test
    void serviceTokenOnTheSwapRead() {
        today("2027-05-10");
        Swap s = workedExample();
        swapped(s);
        awaitSwapInvoice(s.id());

        String bearer = STUB.swapReads.stream().filter(r -> r.swapId().equals(s.id())).findFirst().orElseThrow().bearer();
        assertThat(STUB.issuedTokens).contains(bearer);
        assertThat(ContractStub.payloadOf(bearer)).contains("\"azp\":\"erp-billing\"").contains("\"billing-service\"");
    }

    @Test
    void whatASkipLogs() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.alwaysSwap(s.id(), Answer.ok(ContractStub.fleetSwap(s.id(), UUID.randomUUID(), "2027-05-10", 12, 7512, "0", DENT)));
        Sent sent = swapped(s);

        assertSkipped(s, sent);
    }

    @Test
    void whatASkipLogsForSwapNotFound() {
        today("2027-05-10");
        Swap s = workedExample();
        STUB.clear();
        STUB.always(s.lease().contract(), Answer.ok(ContractStub.contractWithSwaps(s.lease().contract(), "SIGNED", s.lease().customer(),
                NAME, "2027-01-01", 15000, ContractStub.workedExampleRows(), s.id())));
        Sent sent = swapped(s);

        assertSkipped(s, sent);
    }

    // ---- Swap events are applied once ----

    @Test
    void sameEventTwice() {
        today("2027-05-10");
        Swap s = workedExample();
        UUID eventId = UUID.randomUUID();
        swapped(s, eventId);
        swapped(s, eventId);
        awaitSwapInvoice(s.id());
        barrier(WAIT);

        assertThat(swapInvoicesOf(s.id())).isEqualTo(1);
        assertThat(STUB.readsOf(s.lease().contract())).as("contract reads").isEqualTo(1);
        assertThat(STUB.swapReadsOf(s.id())).as("swap reads").isEqualTo(1);
    }

    @Test
    void malformedSwappedEvent() {
        today("2027-05-10");
        UUID contract = UUID.randomUUID();
        Swap good = workedExample();
        String m = "MARKER" + UUID.randomUUID().toString().substring(0, 8);
        sendRaw(contract.toString(), event("ContractVehicleSwapped", UUID.randomUUID(), contract).replace("}", ",\"note\":\"" + m + "\"}"));
        sendRaw(contract.toString(), event("ContractVehicleSwapped", UUID.randomUUID(), contract).replace("}",
                ",\"swapId\":\"not-a-uuid-" + m + "\"}"));
        swapped(good);
        awaitSwapInvoice(good.id());

        assertThat(swapCount(contract)).isZero();
        assertThat(STUB.readsOf(contract)).isZero();
        assertThat(log.all()).doesNotContain(m);
    }
}
