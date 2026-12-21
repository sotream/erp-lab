package lab.erp.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    @Test
    void emptyByDefaultAndRestoredAfterRunAs() {
        assertThat(TenantContext.current()).isEmpty();
        TenantContext.runAs("acme", () -> {
            assertThat(TenantContext.current()).contains("acme");
            TenantContext.runAs("beta", () -> assertThat(TenantContext.current()).contains("beta"));
            assertThat(TenantContext.current()).contains("acme");
        });
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void clearedWhenTheTaskThrows() {
        assertThatThrownBy(() -> TenantContext.runAs("acme", () -> { throw new IllegalStateException("boom"); }))
                .hasMessage("boom");
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void doesNotCrossThreads() throws Exception {
        var seen = new AtomicReference<java.util.Optional<String>>();
        TenantContext.runAs("acme", () -> {
            Thread t = new Thread(() -> seen.set(TenantContext.current()));
            t.start();
            try { t.join(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        });
        assertThat(seen.get()).isEmpty();
    }

    @Test
    void validIdsAreLowercaseSlugs() {
        for (String ok : new String[] {"acme", "beta-2", "a", "0x"}) assertThat(TenantContext.isValid(ok)).as(ok).isTrue();
        for (String bad : new String[] {"", " ", "ACME", "a b", "-a", "a_b", "a;b", "a".repeat(64)}) {
            assertThat(TenantContext.isValid(bad)).as(bad).isFalse();
        }
        assertThat(TenantContext.isValid(null)).isFalse();
        assertThat(TenantContext.isValid(42)).isFalse();
        assertThatThrownBy(() -> TenantContext.runAs("A b", () -> {})).isInstanceOf(IllegalArgumentException.class);
    }
}
