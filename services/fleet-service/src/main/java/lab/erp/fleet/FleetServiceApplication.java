package lab.erp.fleet;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import lab.erp.tenancy.TenancyConfiguration;

@SpringBootApplication
@Import({TenancyConfiguration.class, lab.erp.tenancy.SysJdbc.Config.class})
public class FleetServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FleetServiceApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
