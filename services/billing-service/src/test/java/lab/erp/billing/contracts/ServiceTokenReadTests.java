package lab.erp.billing.contracts;

import static lab.erp.billing.contracts.ContractStub.Answer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lab.erp.billing.SettableClockConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ServiceTokenReadTests extends ContractEventsTestBase {

    static final String REJECTED = "billing-service role or secret rejected";

    static Answer signedBody(UUID id, int rows) {
        return Answer.ok(ContractStub.contract(id, "SIGNED", UUID.randomUUID(), "Token Leasing GmbH", ContractStub.simpleRows(rows)));
    }

    @Test
    void serviceTokenOnTheRead() {
        UUID id = UUID.randomUUID();
        STUB.always(id, signedBody(id, 2));
        signed(id);
        awaitInvoices(id, 2);

        String bearer = STUB.reads.stream().filter(r -> r.contractId().equals(id)).findFirst().orElseThrow().bearer();
        assertThat(STUB.issuedTokens).contains(bearer);
        String payload = ContractStub.payloadOf(bearer);
        assertThat(payload).contains("\"azp\":\"erp-billing\"").contains("\"billing-service\"");
        assertThat(STUB.tokenRequests).allMatch(t -> t.contains("grant_type=client_credentials"));
    }

    @Test
    void contractServiceUnavailableThenBack() {
        UUID id = UUID.randomUUID();
        STUB.on(id, r -> r.attempt() <= 2 ? Answer.status(503) : signedBody(id, 3));
        signed(id);
        awaitInvoices(id, 3);
        barrier();

        assertThat(STUB.readsOf(id)).isEqualTo(3);
        assertThat(invoiceCount(id)).isEqualTo(3);
    }

    @Test
    void otherContractsOnThePartitionWait() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        AtomicBoolean up = new AtomicBoolean();
        STUB.on(a, r -> up.get() ? signedBody(a, 2) : Answer.status(503));
        STUB.always(b, signedBody(b, 2));
        signed(a);
        signed(b);

        await().atMost(Duration.ofSeconds(12)).until(() -> STUB.readsOf(a) >= 3);
        assertThat(STUB.readsOf(b)).isZero();
        assertThat(invoiceCount(b)).isZero();

        up.set(true);
        awaitInvoices(a, 2);
        awaitInvoices(b, 2);
        var order = STUB.reads.stream().filter(r -> r.contractId().equals(a) || r.contractId().equals(b)).toList();
        int firstB = order.indexOf(order.stream().filter(r -> r.contractId().equals(b)).findFirst().orElseThrow());
        assertThat(order.subList(0, firstB)).allMatch(r -> r.contractId().equals(a));
        assertThat(order.get(firstB - 1).contractId()).isEqualTo(a);
    }

    @Test
    void cancelWaitsBehindAFailingRead() {
        UUID id = UUID.randomUUID();
        AtomicBoolean up = new AtomicBoolean();
        STUB.on(id, r -> up.get() ? signedBody(id, 3) : Answer.status(503));
        signed(id);
        cancelled(id);

        await().atMost(Duration.ofSeconds(12)).until(() -> STUB.readsOf(id) >= 3);
        assertThat(invoiceCount(id)).isZero();

        up.set(true);
        awaitInvoices(id, 3);
        await().atMost(Duration.ofSeconds(12)).until(() -> count(id, "VOID") == 3);
    }

    @Test
    void staleTokenThenANewOne() {
        UUID id = UUID.randomUUID();
        STUB.on(id, r -> r.attempt() == 1 ? Answer.status(401)
                : r.bearer().equals(firstBearer(id)) ? Answer.status(401) : signedBody(id, 2));
        signed(id);
        awaitInvoices(id, 2);

        var reads = STUB.reads.stream().filter(r -> r.contractId().equals(id)).toList();
        assertThat(reads).hasSizeGreaterThanOrEqualTo(2);
        assertThat(reads.getLast().bearer()).isNotEqualTo(reads.getFirst().bearer());
        assertThat(STUB.issuedTokens).contains(reads.getLast().bearer());
    }

    private String firstBearer(UUID id) {
        return STUB.reads.stream().filter(r -> r.contractId().equals(id)).findFirst().orElseThrow().bearer();
    }

    @Test
    void roleMissingThenGranted() {
        UUID id = UUID.randomUUID();
        STUB.on(id, r -> r.attempt() <= 3 ? Answer.status(403) : signedBody(id, 3));
        signed(id);
        awaitInvoices(id, 3);
        barrier();

        assertThat(invoiceCount(id)).isEqualTo(3);
        assertThat(STUB.readsOf(id)).isEqualTo(4);
    }

    @ParameterizedTest(name = "rejectedCredentialsAreReportedNotFlooded {0}")
    @ValueSource(ints = {401, 403})
    void rejectedCredentialsAreReportedNotFlooded(int status) {
        SettableClockConfig.CLOCK.advance(Duration.ofMinutes(2)); // a previous test's ERROR is long over
        UUID id = UUID.randomUUID();
        STUB.always(id, Answer.status(status));
        signed(id);

        for (int minute = 1; minute <= 3; minute++) {
            int expected = minute;
            await().atMost(Duration.ofSeconds(12)).until(() -> rejected() == expected);
            int reads = STUB.readsOf(id);
            await().atMost(Duration.ofSeconds(12)).until(() -> STUB.readsOf(id) >= reads + 3);
            assertThat(rejected()).isEqualTo(expected);
            SettableClockConfig.CLOCK.advance(Duration.ofSeconds(61));
        }
        await().atMost(Duration.ofSeconds(12)).until(() -> rejected() == 4);

        List<String> lines = log.errors().stream().filter(m -> m.contains(REJECTED)).toList();
        for (String line : lines) {
            assertThat(line).doesNotContain(id.toString()).doesNotContain("eyJ").doesNotContain("Bearer");
            STUB.issuedTokens.forEach(t -> assertThat(line).doesNotContain(t));
        }
    }

    private long tokenRefused() {
        return log.errors().stream().filter(m -> m.contains(REJECTED) && m.contains("token endpoint")).count();
    }

    @Test
    void tokenEndpointRefusesTheClientThenAcceptsIt() {
        SettableClockConfig.CLOCK.advance(Duration.ofMinutes(2)); // a previous test's ERROR is long over
        UUID id = UUID.randomUUID();
        // a first 401 drops any token cached by an earlier test, so the next read must ask the token endpoint
        STUB.on(id, r -> r.attempt() == 1 ? Answer.status(401) : signedBody(id, 2));
        STUB.rejectTokens.set(true);
        signed(id);

        await().atMost(Duration.ofSeconds(12)).until(() -> !STUB.tokenRequests.isEmpty());
        SettableClockConfig.CLOCK.advance(Duration.ofSeconds(61)); // any ERROR from the 401 is out of the minute
        await().atMost(Duration.ofSeconds(12)).until(() -> tokenRefused() >= 1);
        long logged = tokenRefused();
        int calls = STUB.tokenRequests.size();
        await().atMost(Duration.ofSeconds(12)).until(() -> STUB.tokenRequests.size() >= calls + 3); // it retries
        assertThat(tokenRefused()).isEqualTo(logged); // once a minute, not per retry
        assertThat(invoiceCount(id)).isZero();

        STUB.rejectTokens.set(false);
        awaitInvoices(id, 2);
    }

    private long rejected() {
        return log.errors().stream().filter(m -> m.contains(REJECTED)).count();
    }

    @Test
    void otherClientErrorsAndRedirects() {
        UUID id = UUID.randomUUID();
        STUB.on(id, r -> switch (r.attempt()) {
            case 1 -> Answer.status(400);
            case 2 -> Answer.status(429);
            case 3 -> Answer.redirect(STUB.baseUrl() + "/elsewhere");
            default -> signedBody(id, 2);
        });
        signed(id);
        awaitInvoices(id, 2);
        barrier();

        assertThat(STUB.readsOf(id)).isEqualTo(4);
        assertThat(STUB.elsewhereHits.get()).isZero();
        assertThat(invoiceCount(id)).isEqualTo(2);
    }

    @Test
    void unknownContract() {
        UUID unknown = UUID.randomUUID(), next = UUID.randomUUID();
        STUB.always(unknown, Answer.notFoundProblem());
        STUB.always(next, signedBody(next, 2));
        Sent s = signed(unknown);
        signed(next);
        awaitInvoices(next, 2);

        assertThat(processed(s.eventId())).isTrue();
        assertThat(invoiceCount(unknown)).isZero();
        assertThat(STUB.readsOf(unknown)).isEqualTo(1);
    }

    @Test
    void notFoundFromAWrongUrl() {
        UUID id = UUID.randomUUID();
        AtomicBoolean fixed = new AtomicBoolean();
        STUB.on(id, r -> fixed.get() ? signedBody(id, 2) : Answer.plain404());
        Sent s = signed(id);

        await().atMost(Duration.ofSeconds(12)).until(() -> STUB.readsOf(id) >= 3);
        assertThat(log.errors()).anyMatch(m -> !m.isBlank());
        assertThat(log.events.stream().anyMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR
                && e.getLoggerName().startsWith("lab.erp.billing"))).isTrue();
        assertThat(invoiceCount(id)).isZero();
        assertThat(processed(s.eventId())).isFalse();

        fixed.set(true);
        awaitInvoices(id, 2);
    }
}
