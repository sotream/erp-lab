package lab.erp.contract;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Captures every exported span in memory (add-observability design D9, D11). Tests opt in with
 * {@code @AutoConfigureTracing} and {@code @Import(TestSpans.Config.class)}. A span processor bean, not a
 * SpanExporter bean, so the spans arrive synchronously and not through the batch processor.
 */
public final class TestSpans {

    public static final InMemorySpanExporter EXPORTER = InMemorySpanExporter.create();

    private TestSpans() {}

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {
        @Bean
        SpanProcessor inMemorySpanProcessor() {
            return SimpleSpanProcessor.create(EXPORTER);
        }
    }

    public static List<SpanData> spans() {
        return EXPORTER.getFinishedSpanItems();
    }

    /** Every string a span shows to the outside: its name, attribute values, event names and event attribute values. */
    public static List<String> texts(List<SpanData> spans) {
        List<String> out = new ArrayList<>();
        for (SpanData s : spans) {
            out.add(s.getName());
            s.getAttributes().forEach((k, v) -> out.add(String.valueOf(v)));
            s.getEvents().forEach(e -> {
                out.add(e.getName());
                e.getAttributes().forEach((k, v) -> out.add(String.valueOf(v)));
            });
        }
        return out;
    }

    /** Name and attributes of one span in one string, for assertion messages and substring checks. */
    public static String describe(SpanData s) {
        return s.getName() + " " + s.getAttributes();
    }
}
