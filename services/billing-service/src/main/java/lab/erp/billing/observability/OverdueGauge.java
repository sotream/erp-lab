package lab.erp.billing.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Overdue invoices of all tenants (add-observability D8, ADR 0025): a count at scrape time, NaN when the query fails. */
@Configuration(proxyBeanMethods = false)
class OverdueGauge {

    @Bean
    Object overdueInvoicesGauge(MeterRegistry registry, lab.erp.tenancy.SysJdbc sys) {
        Gauge.builder("erp.invoices.overdue", () -> {
                    try {
                        return sys.template().queryForObject("select count(*) from invoice where status = 'OVERDUE'", Double.class);
                    } catch (RuntimeException e) {
                        return Double.NaN;
                    }
                })
                .strongReference(true)
                .register(registry);
        return new Object();
    }
}
