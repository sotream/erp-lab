package lab.erp.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lab.erp.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OutboxWriterTest {

    JdbcTemplate jdbc;
    JsonMapper json = JsonMapper.builder().build();
    OutboxWriter writer;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        writer = new OutboxWriter(jdbc, json, clock, mock(Tracer.class), mock(Propagator.class));
    }

    /** Events carry the current tenant (spec tenant-events), so every append runs as one. */
    private void append(String topic, String key, String type, Map<String, ?> fields) {
        TenantContext.runAs("acme", () -> writer.append(topic, key, type, fields));
    }

    private void refused(String field, Object value) {
        String type = value.getClass().getName();
        Map<String, Object> f = new LinkedHashMap<>();
        f.put(field, value);
        assertThatThrownBy(() -> append("topic", "key", "Type", f))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(field)
                .hasMessageContaining(type)
                .hasMessageNotContaining(String.valueOf(value));
        verifyNoInteractions(jdbc);
    }

    @Test
    void plainValuesAreWritten() throws Exception {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("text", "abc");
        f.put("int", 7);
        f.put("long", 8_000_000_000L);
        f.put("decimal", new BigDecimal("12.50"));
        f.put("flag", true);
        append("topic", "key", "Type", f);

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(anyString(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture(),
                args.capture());
        // payload is the one String argument that parses as a JSON object with our fields
        JsonNode p = null;
        for (Object a : args.getAllValues()) {
            if (a instanceof String s && s.startsWith("{")) p = json.readTree(s);
        }
        assertThat(p).as("payload argument").isNotNull();
        assertThat(p.get("text").isString()).isTrue();
        assertThat(p.get("int").isNumber()).isTrue();
        assertThat(p.get("long").isNumber()).isTrue();
        assertThat(p.get("decimal").isNumber()).isTrue();
        assertThat(p.get("flag").isBoolean()).isTrue();
        List<String> names = p.propertyNames().stream().toList();
        assertThat(names).containsSubsequence("eventId", "type", "occurredAt", "tenantId");
        assertThat(names.indexOf("text")).isGreaterThan(names.indexOf("occurredAt"));
    }

    @Test
    void uuidValueIsRefused() {
        refused("vehicleId", UUID.fromString("00000000-0000-0000-0000-00000000abcd"));
    }

    @Test
    void dateValueIsRefused() {
        refused("day", LocalDate.of(2026, 5, 17));
    }

    @Test
    void listValueIsRefused() {
        refused("items", List.of("secret-item"));
    }

    @Test
    void mapValueIsRefused() {
        refused("nested", Map.of("k", "secret-v"));
    }

    @Test
    void nullValueIsRefused() {
        Map<String, Object> f = new HashMap<>();
        f.put("amount", null);
        assertThatThrownBy(() -> append("topic", "key", "Type", f)).hasMessageContaining("amount");
        verifyNoInteractions(jdbc);
    }

    @Test
    void payloadCarriesTheCurrentTenantRightAfterTheHeader() throws Exception {
        TenantContext.runAs("beta", () -> writer.append("topic", "key", "Type", Map.of("n", 1)));
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(anyString(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture(),
                args.capture());
        JsonNode p = null;
        for (Object a : args.getAllValues()) {
            if (a instanceof String s && s.startsWith("{")) p = json.readTree(s);
        }
        assertThat(p.get("tenantId").asString()).isEqualTo("beta");
        assertThat(p.propertyNames().stream().toList()).containsSubsequence("eventId", "type", "occurredAt", "tenantId", "tenantId");
    }

    @Test
    void noTenantMeansNothingIsWritten() {
        assertThatThrownBy(() -> writer.append("topic", "key", "Type", Map.of("n", 1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("tenant");
        verifyNoInteractions(jdbc);
    }
}
