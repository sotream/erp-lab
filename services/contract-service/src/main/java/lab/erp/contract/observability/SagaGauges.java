package lab.erp.contract.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import lab.erp.tenancy.SysJdbc;

/**
 * Contracts per saga state (add-observability D8): a count at scrape time, NaN when the query fails. It counts all
 * tenants, so it reads as the system login, which row-level security lets see contracts only (ADR 0025).
 */
@Configuration(proxyBeanMethods = false)
class SagaGauges {

    @Bean
    Object sagaContractGauges(MeterRegistry registry, SysJdbc sys) {
        for (String status : new String[] {"SIGNING", "BUYING_OUT", "RETURNING"}) {
            Gauge.builder("erp.saga.contracts", () -> {
                        try {
                            return sys.template().queryForObject("select count(*) from contract where status = ?", Double.class, status);
                        } catch (RuntimeException e) {
                            return Double.NaN;
                        }
                    })
                    .tag("status", status)
                    .strongReference(true)
                    .register(registry);
        }
        return new Object();
    }
}
