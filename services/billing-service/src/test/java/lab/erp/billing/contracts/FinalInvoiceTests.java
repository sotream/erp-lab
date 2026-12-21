package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static lab.erp.billing.contracts.ContractStub.Damage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.sql.Connection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.junit.jupiter.params.provider.CsvSource;
import lab.erp.billing.SettableClockConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec {@code final-invoice} and the changed {@code billing} requirements, through Kafka: {@code ContractReturned
 * {eventId, type, occurredAt, contractId, returnId}} on contract.contract-events, the contract and the return read
 * from {@link ContractStub} (Fleet: {@code GET /api/fleet/returns/{id}}), results read from the tables
 * ({@code invoice.kind = 'FINAL'}, return_id, return_date, months_of_use, km_per_year, km_allowance, km_driven,
 * km_excess, excess_charge, {@code invoice_damage(invoice_id, position, description, amount)}, {@code outbox}) and
 * from a test consumer on billing.billing-events. Today is moved with the settable clock (Berlin = UTC + 2 in summer).
 */
class FinalInvoiceTests extends ContractEventsTestBase {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String REPLIES = "billing.billing-events";
    static final Duration WAIT = Duration.ofSeconds(5);
    static final List<Damage> WORKED_DAMAGES = List.of(new Damage("Scratched rear bumper", "350.00"),
            new Damage("Cracked windscreen", "420.55"));

    @Autowired KafkaContainer kafkaContainer;
    @Autowired DataSource dataSource;
    @Autowired ApplicationContext context;

    final ExecutorService threads = Executors.newCachedThreadPool();

    Instant clockAtStart;

    @BeforeEach
    void rememberClock() { clockAtStart = SettableClockConfig.CLOCK.instant(); }

    @AfterEach
    void restoreClock() {
        threads.shutdownNow();
        setClock(clockAtStart);
    }

    static void setClock(Instant t) {
        SettableClockConfig.CLOCK.advance(Duration.between(SettableClockConfig.CLOCK.instant(), t));
    }

    /** Berlin noon of the given date. */
    static void today(String date) { setClock(Instant.parse(date + "T10:00:00Z")); }

    // ---- scenario setup ----

    record Lease(UUID contract, UUID ret, UUID vehicle) {}

    /** A RETURNING contract (3 rows) with its return on Fleet; nothing sent yet. */
    Lease returning(String start, int kmPerYear, String returnDate, int startKm, int odometer, List<Damage> damages) {
        return returning(start, kmPerYear, returnDate, startKm, odometer, damages, ContractStub.workedExampleRows(), "\"316.67\"");
    }

    /** As above with the contract's schedule and monthly payment (raw JSON literal, null drops the field) of the test's choice. */
    Lease returning(String start, int kmPerYear, String returnDate, int startKm, int odometer, List<Damage> damages,
            List<ContractStub.Row> rows, String monthlyPaymentJson) {
        Lease l = new Lease(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(),
                l.vehicle(), start, kmPerYear, rows, monthlyPaymentJson)));
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), returnDate,
                startKm, odometer, damages)));
        return l;
    }

    /** The worked example: 15000 km/year from 2027-01-01, returned 2027-08-15, 12 to 11262 km, damages 770.55. */
    Lease workedExample() {
        return returning("2027-01-01", 15000, "2027-08-15", 12, 11262, WORKED_DAMAGES);
    }

    /** 48 stored installments (start 2027-01-01): 1-3 PAID, 4-7 ISSUED, the rest SCHEDULED; then the contract returns. */
    Lease workedExampleWithInstallments() {
        Lease l = workedExample();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "SIGNED", null, l.vehicle(),
                "2027-01-01", 15000, ContractStub.workedExampleRows())));
        signed(l.contract());
        awaitInvoices(l.contract(), 48);
        jdbc.update("update invoice set status = 'PAID', issued_on = issue_date, paid = amount where contract_id = ? and installment <= 3",
                l.contract());
        jdbc.update("update invoice set status = 'ISSUED', issued_on = issue_date where contract_id = ? and installment between 4 and 7",
                l.contract());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(),
                l.vehicle(), "2027-01-01", 15000, ContractStub.workedExampleRows())));
        return l;
    }

    Sent returned(Lease l) { return returned(l, UUID.randomUUID()); }

    Sent returned(Lease l, UUID eventId) {
        String json = event("ContractReturned", eventId, l.contract());
        json = json.substring(0, json.length() - 1) + ",\"returnId\":\"" + l.ret() + "\"}";
        return new Sent(eventId, sendRaw(l.contract().toString(), json));
    }

    // ---- reading ----

    int finalCount(UUID contract) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'FINAL'", Integer.class, contract);
    }

    void awaitFinal(UUID contract) { await().atMost(WAIT).until(() -> finalCount(contract) == 1); }

    Map<String, Object> finalOf(UUID contract) {
        return jdbc.queryForMap("select * from invoice where contract_id = ? and kind = 'FINAL'", contract);
    }

    List<String> damagesOf(Object invoiceId) {
        return jdbc.queryForList("select description, amount from invoice_damage where invoice_id = ? order by position", invoiceId)
                .stream().map(r -> r.get("description") + " " + ((BigDecimal) r.get("amount")).toPlainString()).toList();
    }

    int installmentsIn(UUID contract, String status) {
        return jdbc.queryForObject("select count(*) from invoice where contract_id = ? and kind = 'INSTALLMENT' and status = ?",
                Integer.class, contract, status);
    }

    static LocalDate date(Object o) { return ((java.sql.Date) o).toLocalDate(); }

    static BigDecimal money(Object o) { return (BigDecimal) o; }

    /** Records on billing.billing-events with this key, read from the start by a fresh consumer for {@code window}. */
    List<ConsumerRecord<String, String>> repliesFor(UUID contract, Duration window) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            var infos = consumer.partitionsFor(REPLIES, Duration.ofSeconds(2));
            if (infos == null || infos.isEmpty()) return out;
            List<TopicPartition> parts = infos.stream().map(i -> new TopicPartition(REPLIES, i.partition())).toList();
            consumer.assign(parts);
            consumer.seekToBeginning(parts);
            long end = System.nanoTime() + window.toNanos();
            while (System.nanoTime() < end) {
                for (var r : consumer.poll(Duration.ofMillis(200))) {
                    if (contract.toString().equals(r.key())) out.add(r);
                }
            }
        }
        return out;
    }

    List<ConsumerRecord<String, String>> awaitReplies(UUID contract, int n) {
        await().atMost(WAIT).until(() -> repliesFor(contract, Duration.ofMillis(600)).size() >= n);
        return repliesFor(contract, Duration.ofMillis(600));
    }

    // ---- Final invoice on a return ----

    @Test
    void workedExampleBecomesAFinalInvoice() {
        today("2027-08-15");
        Lease l = workedExampleWithInstallments();
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("11691.66"); // 187.50 + 770.55 + 10420.98 + 312.63
        assertThat(inv.get("installments_voided")).isEqualTo(41);
        assertThat(money(inv.get("remaining_principal"))).isEqualByComparingTo("10420.98");
        assertThat(money(inv.get("termination_penalty"))).isEqualByComparingTo("312.63");
        assertThat(date(inv.get("issue_date"))).isEqualTo(LocalDate.parse("2027-08-15"));
        assertThat(date(inv.get("issued_on"))).isEqualTo(LocalDate.parse("2027-08-15"));
        assertThat(date(inv.get("due_date"))).isEqualTo(LocalDate.parse("2027-08-29"));
        assertThat(inv.get("status")).isEqualTo("ISSUED");
        assertThat(inv.get("installment")).isNull();
        assertThat(inv.get("installments")).isNull();
        assertThat(inv.get("return_id")).isEqualTo(l.ret());
        assertThat(date(inv.get("return_date"))).isEqualTo(LocalDate.parse("2027-08-15"));
        assertThat(inv.get("months_of_use")).isEqualTo(8);
        assertThat(inv.get("km_per_year")).isEqualTo(15000);
        assertThat(inv.get("km_allowance")).isEqualTo(10000);
        assertThat(inv.get("km_driven")).isEqualTo(11250);
        assertThat(inv.get("km_excess")).isEqualTo(1250);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("187.50");
        assertThat(inv.get("customer_name")).isEqualTo("Return Leasing GmbH");
        assertThat(damagesOf(inv.get("id"))).containsExactly("Scratched rear bumper 350.00", "Cracked windscreen 420.55");
    }

    @Test
    void damagesOnly() {
        today("2031-01-01"); // the contract end: nothing voided, 48 months of use, allowance 40000 km
        Lease l = returning("2027-01-01", 10000, "2031-01-01", 0, 30000, List.of(new Damage("Dented door", "120.00")));
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("0.00");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("120.00");
        assertThat(inv.get("status")).isEqualTo("ISSUED");
    }

    @Test
    void secondReturnedEvent() {
        today("2027-08-15");
        Lease l = workedExample();
        returned(l);
        awaitFinal(l.contract());
        UUID invoiceId = (UUID) finalOf(l.contract()).get("id");
        var before = finalOf(l.contract());
        awaitReplies(l.contract(), 1);
        int contractReads = STUB.readsOf(l.contract()), fleetReads = STUB.fleetReadsOf(l.ret());

        Sent second = returned(l);
        barrier(WAIT);

        assertThat(processed(second.eventId())).isTrue();
        assertThat(finalCount(l.contract())).isEqualTo(1);
        assertThat(finalOf(l.contract())).isEqualTo(before);
        assertThat(STUB.readsOf(l.contract())).isEqualTo(contractReads);
        assertThat(STUB.fleetReadsOf(l.ret())).isEqualTo(fleetReads);
        var replies = awaitReplies(l.contract(), 2);
        assertThat(replies).hasSize(2);
        for (var r : replies) assertThat(JSON.readTree(r.value()).get("invoiceId").asString()).isEqualTo(invoiceId.toString());
    }

    // ---- dates and status ----

    @Test
    void nothingToCharge() {
        today("2031-01-01"); // the contract end: 48 months, allowance 40000 km, driven exactly 40000
        Lease l = returning("2027-01-01", 10000, "2031-01-01", 0, 40000, List.of());
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("0.00");
        assertThat(inv.get("status")).isEqualTo("PAID");
        assertThat(awaitReplies(l.contract(), 1)).hasSize(1);
    }

    @Test
    void issuedLaterThanTheReturn() {
        today("2027-08-17");
        Lease l = workedExample();
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(date(inv.get("issue_date"))).isEqualTo(LocalDate.parse("2027-08-17"));
        assertThat(date(inv.get("issued_on"))).isEqualTo(LocalDate.parse("2027-08-17"));
        assertThat(date(inv.get("due_date"))).isEqualTo(LocalDate.parse("2027-08-31"));
        assertThat(date(inv.get("return_date"))).isEqualTo(LocalDate.parse("2027-08-15"));
        assertThat(inv.get("months_of_use")).isEqualTo(8);
    }

    @Test
    void issueDateIsBerlinToday() {
        setClock(Instant.parse("2027-08-16T22:30:00Z")); // 00:30 on the 17th in Berlin
        Lease l = workedExample();
        returned(l);
        awaitFinal(l.contract());

        assertThat(date(finalOf(l.contract()).get("issue_date"))).isEqualTo(LocalDate.parse("2027-08-17"));
    }

    // ---- voiding ----

    @Test
    void workedExampleVoidsTheRest() {
        today("2027-08-15");
        Lease l = workedExampleWithInstallments();
        returned(l);
        awaitFinal(l.contract());

        for (int i = 1; i <= 7; i++) {
            assertThat(invoice(l.contract(), i).get("status")).as("installment " + i).isEqualTo(i <= 3 ? "PAID" : "ISSUED");
        }
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(41);
        assertThat(invoice(l.contract(), 8).get("status")).isEqualTo("VOID");
        assertThat(invoice(l.contract(), 48).get("status")).isEqualTo("VOID");
        assertThat(invoice(l.contract(), 8).get("issued_on")).isNull();
    }

    @Test
    void nextInstallmentAlreadyIssued() {
        today("2027-08-20");
        Lease l = returning("2027-01-01", 15000, "2027-08-20", 12, 11262, WORKED_DAMAGES);
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "SIGNED", null, l.vehicle(),
                "2027-01-01", 15000, ContractStub.workedExampleRows())));
        signed(l.contract());
        awaitInvoices(l.contract(), 48);
        jdbc.update("update invoice set status = 'ISSUED', issued_on = issue_date where contract_id = ? and installment <= 8", l.contract());
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(),
                l.vehicle(), "2027-01-01", 15000, ContractStub.workedExampleRows())));
        returned(l);
        awaitFinal(l.contract());

        assertThat(invoice(l.contract(), 8).get("status")).isEqualTo("ISSUED");
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(40);
        assertThat(invoice(l.contract(), 9).get("status")).isEqualTo("VOID");
    }

    @Test
    void dueOnTheReturnDate() {
        today("2027-09-01");
        Lease l = workedExample();
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), "2027-09-01", 12,
                11262, WORKED_DAMAGES)));
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "SIGNED", null, l.vehicle(),
                "2027-01-01", 15000, ContractStub.workedExampleRows())));
        signed(l.contract());
        awaitInvoices(l.contract(), 48);
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(),
                l.vehicle(), "2027-01-01", 15000, ContractStub.workedExampleRows())));
        returned(l);
        awaitFinal(l.contract());

        assertThat(invoice(l.contract(), 8).get("due_date").toString()).isEqualTo("2027-09-01");
        assertThat(invoice(l.contract(), 8).get("status")).isEqualTo("SCHEDULED");
        assertThat(invoice(l.contract(), 9).get("status")).isEqualTo("VOID");
    }

    @Test
    void billingLaggedBehindAReturn() {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "CLOSED", l.ret(), l.vehicle(),
                "2027-01-01", 15000, ContractStub.workedExampleRows())));
        signed(l.contract());
        returned(l);
        awaitFinal(l.contract());

        assertThat(invoiceCount(l.contract())).isEqualTo(49);
        assertThat(installmentsIn(l.contract(), "SCHEDULED")).isEqualTo(7); // due 2027-02-01 .. 2027-08-01
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(41);
    }

    @ParameterizedTest(name = "signedForAReturnedContract {0}")
    @ValueSource(strings = {"RETURNING", "CLOSED"})
    void signedForAReturnedContract(String status) {
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.ok(ContractStub.contractAfterReturn(id, status, UUID.randomUUID(), UUID.randomUUID(),
                "2027-01-01", 15000, ContractStub.simpleRows(3))));
        signed(id);
        awaitInvoices(id, 3);

        assertThat(count(id, "SCHEDULED")).isEqualTo(3);
    }

    // ---- the read is checked ----

    @Test
    void returnNotFound() {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.clear();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(), l.vehicle(),
                "2027-01-01", 15000, ContractStub.simpleRows(3))));
        Sent s = returned(l);
        Lease next = workedExample();
        returned(next);
        awaitFinal(next.contract());

        assertThat(processed(s.eventId())).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(STUB.fleetReadsOf(l.ret())).isEqualTo(1);
    }

    @ParameterizedTest(name = "returnOfAnotherContract {0}")
    @ValueSource(strings = {"contract", "vehicle"})
    void returnOfAnotherContract(String which) {
        today("2027-08-15");
        Lease l = workedExample();
        UUID otherContract = which.equals("contract") ? UUID.randomUUID() : l.contract();
        UUID otherVehicle = which.equals("vehicle") ? UUID.randomUUID() : l.vehicle();
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), otherContract, otherVehicle, "2027-08-15",
                12, 11262, WORKED_DAMAGES)));
        Sent s = returned(l);
        barrier(WAIT);

        assertThat(processed(s.eventId())).isTrue();
        assertThat(finalCount(l.contract())).isZero();
    }

    @ParameterizedTest(name = "badReturnBody {0}")
    @ValueSource(strings = {"odometer below start km", "eleven damage lines", "zero damage amount", "empty description",
            "exponent damage amount", "plus-signed damage amount"})
    void badReturnBody(String defect) {
        today("2027-08-15");
        Lease l = workedExample();
        List<Damage> damages = switch (defect) {
            case "eleven damage lines" -> java.util.Collections.nCopies(11, new Damage("Scratch", "10.00"));
            case "zero damage amount" -> List.of(new Damage("Scratch", "0.00"));
            case "empty description" -> List.of(new Damage("", "10.00"));
            case "exponent damage amount" -> List.of(new Damage("Scratch", "1E+3"));
            case "plus-signed damage amount" -> List.of(new Damage("Scratch", "+100.00"));
            default -> WORKED_DAMAGES;
        };
        int odometer = defect.startsWith("odometer") ? 5 : 11262;
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), "2027-08-15", 12,
                odometer, damages)));
        Sent s = returned(l);
        barrier(WAIT);

        assertThat(processed(s.eventId())).isTrue();
        assertThat(finalCount(l.contract())).isZero();
    }

    @ParameterizedTest(name = "returnedContractWithoutItsTerms {0}")
    @ValueSource(strings = {"kmPerYear", "startDate"})
    void returnedContractWithoutItsTerms(String missing) {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(), l.vehicle(),
                missing.equals("startDate") ? null : "2027-01-01", missing.equals("kmPerYear") ? null : 15000,
                ContractStub.simpleRows(3))));
        Sent s = returned(l);
        barrier(WAIT);

        assertThat(processed(s.eventId())).isTrue();
        assertThat(finalCount(l.contract())).isZero();
    }

    @ParameterizedTest(name = "contractStartDateOutOfRange {0}")
    @ValueSource(strings = {"+999999999-01-01", "-999999999-01-01", "2027-09-01"})
    void contractStartDateOutOfRange(String startDate) {
        today("2027-08-15");
        // the last value lies after the return date 2027-08-15
        Lease l = returning(startDate, 15000, "2027-08-15", 12, 11262, WORKED_DAMAGES);
        UUID eventId = UUID.randomUUID();
        Sent s = returned(l, eventId);
        Lease next = workedExample();
        returned(next);
        awaitFinal(next.contract());

        assertThat(processed(eventId)).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(STUB.readsOf(l.contract())).as("contract reads").isEqualTo(1);
        var lines = log.errors().stream().filter(m -> m.contains(l.contract().toString())).toList();
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).contains(TOPIC).contains(String.valueOf(s.offset()))
                .doesNotContain("{").doesNotContain(startDate).doesNotContain("Return Leasing")
                .doesNotContain(l.ret().toString());
    }

    @Test
    void contractNotReturning() {
        today("2027-08-15");
        Lease signed = workedExample();
        STUB.always(signed.contract(), Answer.ok(ContractStub.contractAfterReturn(signed.contract(), "SIGNED", null,
                signed.vehicle(), "2027-01-01", 15000, ContractStub.simpleRows(3))));
        Lease other = workedExample();
        STUB.always(other.contract(), Answer.ok(ContractStub.contractAfterReturn(other.contract(), "RETURNING",
                UUID.randomUUID(), other.vehicle(), "2027-01-01", 15000, ContractStub.simpleRows(3))));
        Sent a = returned(signed);
        Sent b = returned(other);
        barrier(WAIT);

        assertThat(processed(a.eventId())).isTrue();
        assertThat(processed(b.eventId())).isTrue();
        assertThat(finalCount(signed.contract())).isZero();
        assertThat(finalCount(other.contract())).isZero();
    }

    @Test
    void contractNotFoundIsSkipped() {
        UUID contract = UUID.randomUUID();
        Lease l = new Lease(contract, UUID.randomUUID(), UUID.randomUUID());
        Sent s = returned(l);
        barrier(WAIT);

        assertThat(processed(s.eventId())).isTrue();
        assertThat(finalCount(contract)).isZero();
    }

    @Test
    void whatASkipLogs() {
        today("2027-08-15");
        Lease l = workedExample();
        UUID eventId = UUID.randomUUID();
        STUB.clear();
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(), l.vehicle(),
                "2027-01-01", 15000, ContractStub.simpleRows(3))));
        Sent s = returned(l, eventId);
        await().atMost(WAIT).until(() -> processed(eventId));

        var lines = log.errors().stream().filter(m -> m.contains(l.contract().toString())).toList();
        assertThat(lines).hasSize(1);
        String line = lines.getFirst();
        assertThat(line).contains(TOPIC).contains(String.valueOf(s.offset()));
        assertThat(line).doesNotContain(eventId.toString()).doesNotContain("eventId").doesNotContain("{")
                .doesNotContain("Return Leasing").doesNotContain("Scratched").doesNotContain("11691.66")
                .doesNotContain("10420.98").doesNotContain("312.63").doesNotContain(l.ret().toString());
    }

    @Test
    void malformedReturnedEvent() {
        UUID contract = UUID.randomUUID(), good = UUID.randomUUID();
        STUB.always(good, Answer.ok(ContractStub.contract(good, "SIGNED", UUID.randomUUID(), "Dup Leasing GmbH",
                ContractStub.simpleRows(2))));
        String m = "MARKER" + UUID.randomUUID().toString().substring(0, 8);
        sendRaw(contract.toString(), event("ContractReturned", UUID.randomUUID(), contract).replace("}", ",\"note\":\"" + m + "\"}"));
        sendRaw(contract.toString(), event("ContractReturned", UUID.randomUUID(), contract).replace("}",
                ",\"returnId\":\"not-a-uuid-" + m + "\"}"));
        signed(good);
        awaitInvoices(good, 2);

        assertThat(finalCount(contract)).isZero();
        assertThat(STUB.readsOf(contract)).isZero();
        assertThat(log.all()).doesNotContain(m);
    }

    // ---- Rent for a late return (spec final-invoice, design D6 to D8) ----

    /** The worked example (48 months from 2027-01-01, monthly payment 316.67, last row due 2031-01-01) returned on {@code returnDate}. */
    Lease lateWorked(String returnDate, int startKm, int odometer, List<Damage> damages) {
        return returning("2027-01-01", 15000, returnDate, startKm, odometer, damages);
    }

    static boolean lateColumnsAreNull(Map<String, Object> inv) {
        return inv.get("contract_end") == null && inv.get("days_late") == null && inv.get("monthly_payment") == null
                && inv.get("late_return_charge") == null;
    }

    @Test
    void returnOnTheContractEnd() {
        today("2031-01-01");
        Lease l = lateWorked("2031-01-01", 0, 0, List.of(new Damage("Dented door", "120.00")));
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(lateColumnsAreNull(inv)).as("late-return columns").isTrue();
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("120.00");
    }

    @Test
    void earlyReturn() {
        today("2027-08-15");
        Lease l = workedExampleWithInstallments();
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(lateColumnsAreNull(inv)).as("late-return columns").isTrue();
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("11691.66");
        assertThat(inv.get("installments_voided")).isEqualTo(41);
        assertThat(money(inv.get("remaining_principal"))).isEqualByComparingTo("10420.98");
        assertThat(money(inv.get("termination_penalty"))).isEqualByComparingTo("312.63");
    }

    @Test
    void oneDayLate() {
        today("2031-01-02");
        Lease l = lateWorked("2031-01-02", 0, 0, List.of());
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("days_late")).isEqualTo(1);
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("10.56");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("10.56");
    }

    @Test
    void monthlyPaymentNotTheLastRow() {
        today("2031-01-11");
        Lease l = lateWorked("2031-01-11", 0, 0, List.of());
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(date(inv.get("contract_end"))).isEqualTo(LocalDate.parse("2031-01-01"));
        assertThat(inv.get("days_late")).isEqualTo(10);
        assertThat(money(inv.get("monthly_payment"))).isEqualByComparingTo("316.67");
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("105.56"); // not 105.58 from the last row's 316.75
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("105.56");
        assertThat(inv.get("status")).isEqualTo("ISSUED");
    }

    @Test
    void severalMonthsLate() {
        today("2031-03-10");
        Lease l = lateWorked("2031-03-10", 0, 0, List.of());
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("days_late")).isEqualTo(68);
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("717.79");
    }

    @Test
    void contractEndOnAClampedMonthEnd() {
        today("2028-03-01");
        List<ContractStub.Row> rows = new ArrayList<>();
        for (int i = 1; i <= 13; i++) {
            rows.add(new ContractStub.Row(i, LocalDate.parse("2027-01-31").plusMonths(i).toString(), "100.00"));
        }
        Lease l = returning("2027-01-31", 15000, "2028-03-01", 0, 0, List.of(), rows, "\"316.67\"");
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(date(inv.get("contract_end"))).isEqualTo(LocalDate.parse("2028-02-29"));
        assertThat(inv.get("days_late")).isEqualTo(1);
    }

    @Test
    void lateReturnWithExcessAndDamages() {
        today("2031-01-11");
        // 49 months of use, allowance 61250 km, 62500 driven: excess 1250 km = 187.50
        Lease l = lateWorked("2031-01-11", 12, 62512, List.of(new Damage("Scratched rear bumper", "350.00")));
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("187.50");
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("105.56");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("643.06");
    }

    @Test
    void lateReturnIssuedLaterThanTheReturn() {
        today("2031-01-14");
        Lease l = lateWorked("2031-01-11", 0, 0, List.of());
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(date(inv.get("issue_date"))).isEqualTo(LocalDate.parse("2031-01-14"));
        assertThat(inv.get("days_late")).isEqualTo(10);
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("105.56");
    }

    @Test
    void rentThatRoundsToZero() {
        today("2031-01-02");
        Lease l = returning("2027-01-01", 15000, "2031-01-02", 0, 0, List.of(new Damage("Dented door", "10.00")),
                ContractStub.workedExampleRows(), "\"0.01\"");
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("days_late")).isEqualTo(1);
        assertThat(money(inv.get("monthly_payment"))).isEqualByComparingTo("0.01");
        assertThat(inv.get("late_return_charge")).as("a 0.00 line, not a missing one").isNotNull();
        assertThat(money(inv.get("late_return_charge"))).isEqualByComparingTo("0.00");
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("10.00");
    }

    // ---- The monthly payment is checked ----

    @Test
    void returnedContractWithoutItsMonthlyPayment() {
        today("2027-08-15");
        Lease l = returning("2027-01-01", 15000, "2027-08-15", 12, 11262, WORKED_DAMAGES, ContractStub.workedExampleRows(), null);
        UUID eventId = UUID.randomUUID();
        Sent s = returned(l, eventId);
        Lease next = workedExample();
        returned(next);
        awaitFinal(next.contract());

        assertThat(processed(eventId)).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(STUB.readsOf(l.contract())).as("contract reads").isEqualTo(1);
        var lines = log.errors().stream().filter(m -> m.contains(l.contract().toString())).toList();
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).contains(TOPIC).contains(String.valueOf(s.offset())).doesNotContain("{");
    }

    @ParameterizedTest(name = "badMonthlyPayment {0}")
    @ValueSource(strings = {"\"0.00\"", "\"-1.00\"", "\"316.675\"", "\"1000000.01\"", "\"1e400\"", "\"1E+3\"", "\"+316.67\"",
            "\"100.000\"", "316.67"})
    void badMonthlyPayment(String literal) {
        today("2027-08-15");
        Lease l = returning("2027-01-01", 15000, "2027-08-15", 12, 11262, WORKED_DAMAGES, ContractStub.workedExampleRows(), literal);
        UUID eventId = UUID.randomUUID();
        Sent s = returned(l, eventId);
        Lease next = workedExample();
        returned(next);
        awaitFinal(next.contract());

        String value = literal.replace("\"", "");
        assertThat(processed(eventId)).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(STUB.readsOf(l.contract())).as("contract reads").isEqualTo(1);
        var lines = log.errors().stream().filter(m -> m.contains(l.contract().toString())).toList();
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).contains(TOPIC).contains(String.valueOf(s.offset())).doesNotContain("{")
                .doesNotContain(value);
    }

    // ---- Early termination (spec early-termination, design D2 to D7) ----

    /**
     * {@code signRows} signed (all installments SCHEDULED), the first {@code paid} set PAID and up to {@code issued}
     * ISSUED, then a RETURNING contract with {@code returnRows} and its return on {@code returnDate} (start km 0).
     */
    Lease seeded(String returnDate, int paid, int issued, int odometer, List<Damage> damages, List<ContractStub.Row> signRows,
            List<ContractStub.Row> returnRows, String monthlyPaymentJson) {
        Lease l = returning("2027-01-01", 15000, returnDate, 0, odometer, damages, returnRows, monthlyPaymentJson);
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "SIGNED", null, l.vehicle(),
                "2027-01-01", 15000, signRows)));
        signed(l.contract());
        awaitInvoices(l.contract(), signRows.size());
        jdbc.update("update invoice set status = 'PAID', issued_on = issue_date, paid = amount where contract_id = ? and installment <= ?",
                l.contract(), paid);
        jdbc.update("update invoice set status = 'ISSUED', issued_on = issue_date where contract_id = ? and installment > ? and installment <= ?",
                l.contract(), paid, issued);
        STUB.always(l.contract(), Answer.ok(ContractStub.contractAfterReturn(l.contract(), "RETURNING", l.ret(), l.vehicle(),
                "2027-01-01", 15000, returnRows, monthlyPaymentJson)));
        return l;
    }

    /** The worked-example contract, installments 1 to {@code paid} PAID and up to {@code issued} ISSUED, no km and no damages. */
    Lease seededWorked(String returnDate, int paid, int issued, List<Damage> damages) {
        return seeded(returnDate, paid, issued, 0, damages, ContractStub.workedExampleRows(), ContractStub.workedExampleRows(),
                "\"316.67\"");
    }

    static final List<Damage> DENT = List.of(new Damage("Dented door", "120.00"));

    static boolean earlyColumnsAreNull(Map<String, Object> inv) {
        return inv.containsKey("installments_voided") && inv.get("installments_voided") == null && inv.get("remaining_principal") == null
                && inv.get("termination_penalty") == null;
    }

    void assertPart(UUID contract, int voided, String principal, String penalty) {
        var inv = finalOf(contract);
        assertThat(inv.get("installments_voided")).isEqualTo(voided);
        assertThat(money(inv.get("remaining_principal"))).isEqualByComparingTo(principal);
        assertThat(money(inv.get("termination_penalty"))).isEqualByComparingTo(penalty);
        assertThat(installmentsIn(contract, "VOID")).isEqualTo(voided);
    }

    @Test
    void workedExampleReturnedEarly() {
        today("2027-08-15");
        Lease l = workedExampleWithInstallments();
        returned(l);
        awaitFinal(l.contract());

        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(41);
        assertPart(l.contract(), 41, "10420.98", "312.63");
    }

    @Test
    void returnOnTheContractEndHasNoEarlyTerminationPart() {
        today("2031-01-01");
        Lease l = seededWorked("2031-01-01", 47, 47, DENT);
        returned(l);
        awaitFinal(l.contract());

        assertThat(earlyColumnsAreNull(finalOf(l.contract()))).isTrue();
        assertThat(invoice(l.contract(), 48).get("status")).isEqualTo("SCHEDULED");
        assertThat(money(finalOf(l.contract()).get("amount"))).isEqualByComparingTo("120.00");
    }

    @Test
    void lateReturnHasNoEarlyTerminationPart() {
        today("2031-01-11");
        Lease l = seededWorked("2031-01-11", 47, 48, List.of());
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("days_late")).isEqualTo(10);
        assertThat(earlyColumnsAreNull(inv)).isTrue();
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("105.56");
    }

    @Test
    void lastInstallmentAlreadyIssued() {
        today("2030-12-20");
        Lease l = seededWorked("2030-12-20", 47, 48, DENT);
        returned(l);
        awaitFinal(l.contract());

        assertThat(invoice(l.contract(), 48).get("status")).isEqualTo("ISSUED");
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        var inv = finalOf(l.contract());
        assertThat(earlyColumnsAreNull(inv)).isTrue();
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("120.00");
    }

    @Test
    void everythingVoided() {
        today("2027-01-01");
        Lease l = seededWorked("2027-01-01", 0, 0, List.of());
        returned(l);
        awaitFinal(l.contract());

        assertPart(l.contract(), 48, "12000.00", "360.00");
        assertThat(money(finalOf(l.contract()).get("amount"))).isEqualByComparingTo("12360.00");
    }

    @Test
    void nextInstallmentAlreadyIssuedPaysOffTheRest() {
        today("2027-08-20");
        Lease l = seededWorked("2027-08-20", 3, 8, List.of());
        returned(l);
        awaitFinal(l.contract());

        assertThat(invoice(l.contract(), 8).get("status")).isEqualTo("ISSUED");
        assertPart(l.contract(), 40, "10190.95", "305.73");
        assertThat(money(finalOf(l.contract()).get("amount"))).isEqualByComparingTo("10496.68");
    }

    @Test
    void onlyTheLastInstallmentVoided() {
        today("2030-12-10");
        Lease l = seededWorked("2030-12-10", 47, 47, List.of());
        returned(l);
        awaitFinal(l.contract());

        assertPart(l.contract(), 1, "279.97", "8.40");
        var inv = finalOf(l.contract());
        assertThat(money(inv.get("amount"))).isEqualByComparingTo("288.37");
        assertThat(inv.get("status")).isEqualTo("ISSUED");
    }

    @Test
    void contractWithoutInterest() {
        today("2027-06-15");
        Lease l = seeded("2027-06-15", 0, 5, 0, List.of(), ContractStub.zeroRateRows(), ContractStub.zeroRateRows(), "\"100.00\"");
        returned(l);
        awaitFinal(l.contract());

        assertPart(l.contract(), 7, "700.00", "21.00");
        assertThat(money(finalOf(l.contract()).get("amount"))).isEqualByComparingTo("721.00");
    }

    @ParameterizedTest(name = "halfEvenRounding rows of {0} -> {1} -> {2}")
    @CsvSource({"500.25,1000.50,30.02", "500.75,1001.50,30.04"})
    void halfEvenRounding(String rowPrincipal, String sum, String penalty) {
        today("2027-01-01");
        var rows = ContractStub.rowsWithPrincipals(rowPrincipal, rowPrincipal);
        Lease l = seeded("2027-01-01", 0, 0, 0, List.of(), rows, rows, "\"316.67\"");
        returned(l);
        awaitFinal(l.contract());

        assertPart(l.contract(), 2, sum, penalty);
    }

    @Test
    void zeroPrincipal() {
        today("2027-01-01");
        var rows = ContractStub.rowsWithPrincipals("0.00", "0.00");
        Lease l = seeded("2027-01-01", 0, 0, 0, DENT, rows, rows, "\"316.67\"");
        returned(l);
        awaitFinal(l.contract());

        assertPart(l.contract(), 2, "0.00", "0.00");
        assertThat(money(finalOf(l.contract()).get("amount"))).isEqualByComparingTo("120.00");
    }

    // ---- The schedule principal is checked ----

    void assertSkipped(Lease l, UUID eventId, long offset, String value) {
        Lease next = workedExample();
        returned(next);
        awaitFinal(next.contract());

        assertThat(processed(eventId)).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        var lines = log.errors().stream().filter(m -> m.contains(l.contract().toString())).toList();
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).contains(TOPIC).contains(String.valueOf(offset)).doesNotContain("{");
        if (!value.isEmpty()) assertThat(lines.getFirst()).doesNotContain(value);
    }

    @Test
    void rowWithoutPrincipal() {
        today("2027-08-15");
        var rows = ContractStub.replacing(ContractStub.workedExampleRows(), 20, ContractStub.Row::withoutPrincipal);
        Lease l = seeded("2027-08-15", 3, 7, 0, List.of(), ContractStub.workedExampleRows(), rows, "\"316.67\"");
        UUID eventId = UUID.randomUUID();
        Sent s = returned(l, eventId);
        assertSkipped(l, eventId, s.offset(), "");
    }

    @ParameterizedTest(name = "badPrincipal {0}")
    @ValueSource(strings = {"\"-0.01\"", "\"-0.00\"", "\"1.005\"", "\"10000000000.00\"", "\"1e3\"", "\"\"", "1.00", "\"316.68\""})
    void badPrincipal(String literal) {
        today("2027-08-15");
        var rows = ContractStub.replacing(ContractStub.workedExampleRows(), 20, r -> r.withPrincipalJson(literal));
        Lease l = seeded("2027-08-15", 3, 7, 0, List.of(), ContractStub.workedExampleRows(), rows, "\"316.67\"");
        UUID eventId = UUID.randomUUID();
        Sent s = returned(l, eventId);
        assertSkipped(l, eventId, s.offset(), literal.replace("\"", ""));
    }

    @Test
    void plainWholeNumber() {
        today("2027-08-15");
        var base = ContractStub.workedExampleRows();
        var rows = ContractStub.replacing(ContractStub.replacing(base, 20, r -> r.withPrincipal("5")), 21, r -> r.withPrincipal("0.00"));
        Lease l = seeded("2027-08-15", 3, 7, 0, List.of(), base, rows, "\"316.67\"");
        returned(l);
        awaitFinal(l.contract());

        var expected = ContractStub.principalSum(rows, 8, 48);
        assertThat(expected).isEqualByComparingTo(new BigDecimal("10420.98")
                .subtract(new BigDecimal(base.get(19).principal())).subtract(new BigDecimal(base.get(20).principal()))
                .add(new BigDecimal("5.00")));
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(41);
        assertThat(money(finalOf(l.contract()).get("remaining_principal"))).isEqualByComparingTo(expected);
    }

    @Test
    void principalEqualToThePayment() {
        today("2027-06-15");
        var rows = ContractStub.replacing(ContractStub.zeroRateRows(), 6, r -> r.withPrincipal("100.00"));
        Lease l = seeded("2027-06-15", 0, 5, 0, List.of(), rows, rows, "\"100.00\"");
        returned(l);
        awaitFinal(l.contract());

        assertPart(l.contract(), 7, "700.00", "21.00");
    }

    @Test
    void scheduleShorterThanTheStoredInstallments() {
        today("2027-08-15");
        var shorter = ContractStub.workedExampleRows().subList(0, 47);
        Lease l = seeded("2027-08-15", 3, 7, 0, List.of(), ContractStub.workedExampleRows(), shorter, "\"316.67\"");
        UUID eventId = UUID.randomUUID();
        Sent s = returned(l, eventId);
        Lease next = workedExample();
        returned(next);
        awaitFinal(next.contract());

        assertThat(processed(eventId)).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(installmentsIn(l.contract(), "SCHEDULED")).isEqualTo(41);
        assertThat(installmentsIn(l.contract(), "VOID")).isZero();
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(1))).isEmpty();
        var lines = log.errors().stream().filter(m -> m.contains(l.contract().toString())).toList();
        assertThat(lines).as("ERROR lines").hasSize(1);
        assertThat(lines.getFirst()).contains(TOPIC).contains(String.valueOf(s.offset())).doesNotContain("{")
                .doesNotContain("10420.98").doesNotContain("312.63");
    }

    @Test
    void signedContractWithoutPrincipal() {
        UUID id = UUID.randomUUID();
        var rows = ContractStub.simpleRows(3).stream().map(ContractStub.Row::withoutPrincipal).toList();
        STUB.always(id, Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Seed Leasing GmbH", rows)));
        signed(id);
        awaitInvoices(id, 3);

        assertThat(count(id, "SCHEDULED")).isEqualTo(3);
    }

    // ---- Early termination and concurrent changes ----

    @Test
    void twoReturnedEventsAtOnce() {
        today("2027-08-15");
        Lease l = seededWorked("2027-08-15", 3, 7, List.of());
        returned(l);
        returned(l); // one partition and one consumer: the two events follow each other
        awaitFinal(l.contract());
        barrier(WAIT);

        assertThat(finalCount(l.contract())).isEqualTo(1);
        assertPart(l.contract(), 41, "10420.98", "312.63");
        UUID invoiceId = (UUID) finalOf(l.contract()).get("id");
        var replies = awaitReplies(l.contract(), 2);
        assertThat(replies).hasSize(2);
        for (var r : replies) assertThat(JSON.readTree(r.value()).get("invoiceId").asString()).isEqualTo(invoiceId.toString());
    }

    /** {@code BillingJob} is package-private in another package. */
    void runJob(String businessDate) {
        try {
            Class<?> type = Class.forName("lab.erp.billing.invoice.BillingJob");
            var run = type.getDeclaredMethod("run", LocalDate.class);
            run.setAccessible(true);
            run.invoke(context.getBean(type), LocalDate.parse(businessDate));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    int lockWaiters() {
        return jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                + "and datname = current_database()", Integer.class);
    }

    @Test
    void jobIssuesFirst() {
        today("2027-08-18");
        Lease l = seededWorked("2027-08-15", 3, 7, List.of());
        runJob("2027-08-18"); // issues installment 8 (issue date 2027-08-18)
        assertThat(invoice(l.contract(), 8).get("status")).as("job precondition").isEqualTo("ISSUED");

        returned(l);
        awaitFinal(l.contract());

        assertThat(invoice(l.contract(), 8).get("status")).isEqualTo("ISSUED");
        assertPart(l.contract(), 40, "10190.95", "305.73");
    }

    @Test
    void finalInvoiceFirst() throws Exception {
        today("2027-08-18");
        Lease l = seededWorked("2027-08-15", 3, 7, List.of());
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Future<?> holder = threads.submit(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var ps = c.prepareStatement("select id from invoice where contract_id = ? and installment = 8 for update")) {
                    ps.setObject(1, l.contract());
                    ps.executeQuery();
                }
                locked.countDown();
                assertThat(release.await(30, TimeUnit.SECONDS)).as("never released").isTrue();
                c.commit();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        Future<?> running;
        try {
            returned(l);
            await().atMost(WAIT).until(() -> lockWaiters() >= 1); // the final invoice transaction waits for row 8 first
            running = threads.submit(() -> runJob("2027-08-18"));
            await().atMost(WAIT).until(() -> lockWaiters() >= 2); // then the job, between reading and issuing it
        } finally {
            release.countDown();
        }
        holder.get(30, TimeUnit.SECONDS);
        running.get(30, TimeUnit.SECONDS);
        awaitFinal(l.contract());

        assertThat(invoice(l.contract(), 8).get("status")).isEqualTo("VOID");
        assertThat(invoice(l.contract(), 8).get("issued_on")).isNull();
        assertPart(l.contract(), 41, "10420.98", "312.63");
    }

    // ---- retried failures and the token ----

    @Test
    void fleetUnavailableThenBack() {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.onReturn(l.ret(), r -> r.attempt() <= 2 ? Answer.status(503)
                : Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), "2027-08-15", 12, 11262, WORKED_DAMAGES)));
        returned(l);
        awaitFinal(l.contract());
        barrier(WAIT);

        assertThat(STUB.fleetReadsOf(l.ret())).isEqualTo(3);
        assertThat(finalCount(l.contract())).isEqualTo(1);
    }

    @Test
    void staleTokenOnTheReturnRead() {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.onReturn(l.ret(), r -> {
            if (r.attempt() == 1) return Answer.status(401);
            return Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), "2027-08-15", 12, 11262, WORKED_DAMAGES));
        });
        returned(l);
        awaitFinal(l.contract());

        var reads = STUB.fleetReads.stream().filter(r -> r.returnId().equals(l.ret())).toList();
        assertThat(reads.getLast().bearer()).isNotEqualTo(reads.getFirst().bearer());
    }

    @Test
    void serviceTokenOnTheReturnRead() {
        today("2027-08-15");
        Lease l = workedExample();
        returned(l);
        awaitFinal(l.contract());

        String bearer = STUB.fleetReads.stream().filter(r -> r.returnId().equals(l.ret())).findFirst().orElseThrow().bearer();
        assertThat(STUB.issuedTokens).contains(bearer);
        assertThat(ContractStub.payloadOf(bearer)).contains("\"azp\":\"erp-billing\"").contains("\"billing-service\"");
    }

    // ---- reply, duplicates, outbox ----

    @Test
    void replyFields() throws Exception {
        today("2027-08-15");
        Lease l = workedExample();
        returned(l);
        awaitFinal(l.contract());
        UUID invoiceId = (UUID) finalOf(l.contract()).get("id");

        var records = awaitReplies(l.contract(), 1);
        JsonNode msg = JSON.readTree(records.getFirst().value());
        Path example = Path.of("../../docs/events/FinalInvoiceIssued.json");
        assertThat(example).as("catalog example for FinalInvoiceIssued").exists();
        Set<String> expected = new HashSet<>(JSON.readTree(Files.readString(example)).propertyNames());
        assertThat(new HashSet<>(msg.propertyNames())).isEqualTo(expected)
                .isEqualTo(Set.of("eventId", "type", "occurredAt", "tenantId", "contractId", "invoiceId"));
        assertThat(msg.get("type").asString()).isEqualTo("FinalInvoiceIssued");
        assertThat(msg.get("contractId").asString()).isEqualTo(l.contract().toString());
        assertThat(msg.get("invoiceId").asString()).isEqualTo(invoiceId.toString());
        assertThat(UUID.fromString(msg.get("eventId").asString())).isNotNull();
        assertThat(Instant.parse(msg.get("occurredAt").asString())).isNotNull();
        assertThat(records.getFirst().value()).doesNotContain("11691.66").doesNotContain("10420.98")
                .doesNotContain("312.63").doesNotContain("Scratched");
    }

    @Test
    void sameEventTwice() {
        today("2027-08-15");
        Lease l = workedExample();
        UUID eventId = UUID.randomUUID();
        returned(l, eventId);
        returned(l, eventId);
        awaitFinal(l.contract());
        barrier(WAIT);

        assertThat(finalCount(l.contract())).isEqualTo(1);
        assertThat(STUB.readsOf(l.contract())).isEqualTo(1);
        assertThat(STUB.fleetReadsOf(l.ret())).isEqualTo(1);
        assertThat(awaitReplies(l.contract(), 1)).hasSize(1);
        assertThat(repliesFor(l.contract(), Duration.ofSeconds(2))).hasSize(1);
    }

    @Test
    void brokerUnavailable() {
        UUID contract = UUID.randomUUID(), invoice = UUID.randomUUID(), eventId = UUID.randomUUID();
        var docker = kafkaContainer.getDockerClient();
        docker.pauseContainerCmd(kafkaContainer.getContainerId()).exec();
        boolean paused = true;
        try {
            // an unsent reply as the handler's transaction leaves it (outbox columns as in contract-service V2)
            jdbc.update("insert into outbox (event_id, topic, message_key, payload, created_at) values (?, ?, ?, ?, now())",
                    eventId, REPLIES, contract.toString(), "{\"tenantId\":\"acme\",\"eventId\":\"" + eventId + "\",\"type\":\"FinalInvoiceIssued\","
                            + "\"occurredAt\":\"2027-08-15T10:00:00Z\",\"contractId\":\"" + contract + "\",\"invoiceId\":\"" + invoice + "\"}");
            sleep(3000);
            assertThat(jdbc.queryForObject("select count(*) from outbox where event_id = ? and sent_at is not null",
                    Integer.class, eventId)).isZero();
            docker.unpauseContainerCmd(kafkaContainer.getContainerId()).exec();
            paused = false;
            await().atMost(WAIT).until(() -> jdbc.queryForObject(
                    "select count(*) from outbox where event_id = ? and sent_at is not null", Integer.class, eventId) == 1);
            assertThat(awaitReplies(contract, 1)).hasSize(1);
        } finally {
            if (paused) docker.unpauseContainerCmd(kafkaContainer.getContainerId()).exec();
        }
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void rollbackLeavesNoReply() {
        today("2027-08-15");
        Lease l = workedExampleWithInstallments();
        jdbc.execute("create or replace function fail_outbox() returns trigger language plpgsql as $$ begin raise exception 'rollback test'; end $$");
        jdbc.execute("create trigger fail_outbox before insert on outbox for each row execute function fail_outbox()");
        try {
            returned(l);
            await().atMost(WAIT).until(() -> STUB.fleetReadsOf(l.ret()) >= 2); // the record is retried
            assertThat(finalCount(l.contract())).isZero();
            assertThat(installmentsIn(l.contract(), "VOID")).isZero();
            assertThat(jdbc.queryForObject("select count(*) from outbox where payload::json->>'contractId' = ?",
                    Integer.class, l.contract().toString())).isZero();
        } finally {
            jdbc.execute("drop trigger if exists fail_outbox on outbox");
        }
        awaitFinal(l.contract());
        assertThat(installmentsIn(l.contract(), "VOID")).isEqualTo(41);
    }

    // ---- Prior and billed km after a swap (add-vehicle-swap, spec final-invoice "Km allowance and excess mileage") ----

    /** The return of {@code l} as Fleet answers it with {@code priorKm} (raw JSON literal, null drops the field). */
    void withPriorKm(Lease l, String returnDate, int startKm, int odometer, String priorKmJson) {
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), returnDate, startKm,
                odometer, List.of(), priorKmJson)));
    }

    /** An earlier SWAP invoice by SQL (so these tests do not need the swap handler): {@code kmExcess} km at 0.15, no damages. */
    UUID seedSwapInvoice(UUID contract, int kmExcess, String status) {
        UUID id = UUID.randomUUID();
        BigDecimal charge = new BigDecimal(kmExcess).multiply(new BigDecimal("0.15")).setScale(2);
        jdbc.update("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, due_date, amount, status, "
                + "issued_on, created_at, version, swap_id, swap_date, months_of_use, km_per_year, km_allowance, km_driven, "
                + "km_excess, km_excess_billed, excess_charge) values (?, ?, ?, 'Return Leasing GmbH', 'SWAP', date '2027-05-10', "
                + "date '2027-05-24', ?, ?, date '2027-05-10', now(), 0, ?, date '2027-05-10', 5, 15000, 6250, ?, ?, 0, ?)",
                id, contract, UUID.randomUUID(), charge, status, UUID.randomUUID(), 6250 + kmExcess, kmExcess, charge);
        return id;
    }

    /** Worked-example return of the replacement: start 300, odometer 4300, prior 7500, on 2027-08-15. */
    Lease afterTheSwap() {
        today("2027-08-15");
        Lease l = returning("2027-01-01", 15000, "2027-08-15", 300, 4300, List.of());
        withPriorKm(l, "2027-08-15", 300, 4300, "7500");
        return l;
    }

    @Test
    void returnAfterABilledSwap() {
        Lease l = afterTheSwap();
        seedSwapInvoice(l.contract(), 1250, "ISSUED");
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("months_of_use")).isEqualTo(8);
        assertThat(inv.get("km_allowance")).isEqualTo(10000);
        assertThat(inv.get("km_driven")).isEqualTo(11500);
        assertThat(inv.get("km_excess")).isEqualTo(250);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("37.50");
        assertThat(inv.get("km_excess_billed")).isEqualTo(1250);
    }

    @Test
    void returnAfterASwapWithoutASwapInvoice() {
        today("2027-08-15");
        Lease l = returning("2027-01-01", 15000, "2027-08-15", 300, 5300, List.of());
        withPriorKm(l, "2027-08-15", 300, 5300, "6000");
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("km_driven")).isEqualTo(11000);
        assertThat(inv.get("km_excess")).isEqualTo(1000);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("150.00");
        assertThat(inv.get("km_excess_billed")).as("no swap invoice, no kmExcessBilled").isNull();
    }

    @Test
    void lessDrivenAfterABilledSwap() {
        today("2027-08-15");
        Lease l = returning("2027-01-01", 15000, "2027-08-15", 300, 3300, List.of());
        withPriorKm(l, "2027-08-15", 300, 3300, "7500"); // 10500 km in the lease, allowance 10000
        seedSwapInvoice(l.contract(), 1250, "ISSUED");
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("km_driven")).isEqualTo(10500);
        assertThat(inv.get("km_excess")).isEqualTo(0);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("0.00");
        assertThat(inv.get("km_excess_billed")).isEqualTo(1250);
    }

    @Test
    void creditedSwapInvoiceStillCountsAsBilled() {
        Lease l = afterTheSwap();
        UUID swapInvoice = seedSwapInvoice(l.contract(), 1250, "PAID");
        jdbc.update("update invoice set paid = amount, credited = amount, fees_waived = 0 where id = ?", swapInvoice);
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("km_excess")).isEqualTo(250);
        assertThat(inv.get("km_excess_billed")).isEqualTo(1250);
        assertThat(jdbc.queryForObject("select km_excess from invoice where id = ?", Integer.class, swapInvoice)).isEqualTo(1250);
    }

    @Test
    void returnWithoutPriorKm() {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), "2027-08-15", 12, 11262,
                WORKED_DAMAGES, null)));
        returned(l);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("km_driven")).isEqualTo(11250);
        assertThat(inv.get("km_excess")).isEqualTo(1250);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("187.50");
        assertThat(inv.get("km_excess_billed")).isNull();
    }

    @ParameterizedTest(name = "badPriorKm {0}")
    @ValueSource(strings = {"-1", "2000001", "\"abc\""})
    void badPriorKm(String literal) {
        today("2027-08-15");
        Lease l = workedExample();
        STUB.alwaysReturn(l.ret(), Answer.ok(ContractStub.fleetReturn(l.ret(), l.contract(), l.vehicle(), "2027-08-15", 12, 11262,
                WORKED_DAMAGES, literal)));
        Sent s = returned(l);
        barrier(WAIT);

        assertThat(processed(s.eventId())).isTrue();
        assertThat(finalCount(l.contract())).isZero();
        assertThat(STUB.fleetReadsOf(l.ret())).as("not retried").isEqualTo(1);
    }

    @Test
    void swapAndReturnHandledAtTheSameTime() throws Exception {
        Lease l = afterTheSwap();
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        // the swap handler's transaction: the contract's credit_balance lock, then its SWAP invoice, not yet committed
        Future<?> swap = threads.submit(() -> {
            try (Connection c = dataSource.getConnection()) {
                c.setAutoCommit(false);
                try (var ps = c.prepareStatement("insert into credit_balance (contract_id, balance, updated_at) values (?, 0, now()) "
                        + "on conflict do nothing")) {
                    ps.setObject(1, l.contract());
                    ps.executeUpdate();
                }
                try (var ps = c.prepareStatement("select balance from credit_balance where contract_id = ? for update")) {
                    ps.setObject(1, l.contract());
                    ps.executeQuery();
                }
                try (var ps = c.prepareStatement("insert into invoice (id, contract_id, customer_id, customer_name, kind, issue_date, "
                        + "due_date, amount, status, issued_on, created_at, version, swap_id, swap_date, months_of_use, km_per_year, "
                        + "km_allowance, km_driven, km_excess, km_excess_billed, excess_charge) values (?, ?, ?, 'Return Leasing GmbH', "
                        + "'SWAP', date '2027-05-10', date '2027-05-24', 187.50, 'ISSUED', date '2027-05-10', now(), 0, ?, "
                        + "date '2027-05-10', 5, 15000, 6250, 7500, 1250, 0, 187.50)")) {
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, l.contract());
                    ps.setObject(3, UUID.randomUUID());
                    ps.setObject(4, UUID.randomUUID());
                    ps.executeUpdate();
                }
                locked.countDown();
                assertThat(release.await(30, TimeUnit.SECONDS)).as("never released").isTrue();
                c.commit();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            returned(l);
            await().atMost(WAIT).until(() -> lockWaiters() >= 1); // the return waits for the swap
            sleep(500);
            assertThat(finalCount(l.contract())).as("the return must wait for the swap").isZero();
        } finally {
            release.countDown();
        }
        swap.get(30, TimeUnit.SECONDS);
        awaitFinal(l.contract());

        var inv = finalOf(l.contract());
        assertThat(inv.get("km_excess_billed")).isEqualTo(1250);
        assertThat(inv.get("km_excess")).isEqualTo(250);
        assertThat(money(inv.get("excess_charge"))).isEqualByComparingTo("37.50");
    }
}
