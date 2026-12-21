package lab.erp.billing;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@Import({lab.erp.tenancy.TenancyConfiguration.class, lab.erp.tenancy.SysJdbc.Config.class})
@ConfigurationPropertiesScan
@EnableScheduling // the billing job needs this independent of the library
public class BillingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BillingServiceApplication.class, args);
    }

    // UTC per design D3; convert to Europe/Berlin where a business date is needed.
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
