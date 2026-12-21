package lab.erp.tenancy;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Cross-tenant reads for work that belongs to no tenant: a gauge over all contracts, the outbox relay (ADR 0025).
 * It connects as {@code <service>_sys}, a login that owns nothing and has no bypass privilege. Row-level security still
 * applies to it; only the tables that need it carry a policy {@code to <service>_sys}, and its grants name the columns of
 * work it may do. Opt in with {@code @Import(SysJdbc.Config.class)} and set {@code erp.tenancy.sys.*}.
 */
public record SysJdbc(JdbcTemplate template) {

    @Configuration(proxyBeanMethods = false)
    public static class Config {
        @Bean
        SysJdbc sysJdbc(Environment env) {
            HikariDataSource ds = DataSourceBuilder.create().type(HikariDataSource.class)
                    .url(env.getRequiredProperty("erp.tenancy.sys.url"))
                    .username(env.getRequiredProperty("erp.tenancy.sys.username"))
                    .password(env.getProperty("erp.tenancy.sys.password", ""))
                    .build();
            ds.setMaximumPoolSize(2);
            ds.setPoolName("sys");
            return new SysJdbc(new JdbcTemplate(ds));
        }
    }
}
