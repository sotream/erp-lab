package lab.erp.billing.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.TestcontainersConfiguration;
import lab.erp.billing.security.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Spec tenant-rollout: the daily job walks the tenants one by one. Each tenant's overdue invoices change and collect fees
 * inside that tenant only. Strict mode: nothing falls back to a default tenant.
 */
@SpringBootTest(properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class BillingJobTenantTests {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("CONTRACT_SERVICE_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_INTERNAL_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_PUBLIC_URL", () -> "http://localhost:8180");
        r.add("ERP_BILLING_CLIENT_SECRET", () -> "test-billing-secret");
        r.add("erp.billing.job.cron", () -> "-");
    }

    @Autowired BillingJob job;
    @Autowired PostgreSQLContainer postgres;

    Connection owner(String tenant) throws SQLException {
        Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), "billing_owner", "owner");
        c.setAutoCommit(false);
        try (var s = c.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
            s.setString(1, tenant);
            s.execute();
        }
        return c;
    }

    @BeforeEach
    void clean() throws SQLException {
        for (String tenant : new String[] {"acme", "beta"}) {
            try (Connection c = owner(tenant)) {
                for (String t : new String[] {"credit_note", "credit_balance", "late_fee", "invoice_payment", "invoice"}) {
                    c.createStatement().executeUpdate("delete from " + t);
                }
                c.commit();
            }
        }
    }

    /** An ISSUED invoice due 2026-11-30, so on 2026-12-15 it is overdue. */
    UUID overdue(String tenant) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = owner(tenant)) {
            c.createStatement().executeUpdate("insert into invoice (id, contract_id, customer_id, customer_name, installment,"
                    + " installments, issue_date, due_date, amount, status, issued_on, created_at, version) values ('" + id
                    + "', '" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'Olena Koval', 1, 12, date '2026-11-01',"
                    + " date '2026-11-30', 316.67, 'ISSUED', date '2026-11-01', now(), 0)");
            c.commit();
        }
        return id;
    }

    String[] state(String tenant, UUID id) throws SQLException {
        try (Connection c = owner(tenant)) {
            var rs = c.createStatement().executeQuery("select status, late_fees::text, (select count(*) from late_fee f"
                    + " where f.invoice_id = i.id)::text, tenant_id from invoice i where id = '" + id + "'");
            if (!rs.next()) return null;
            return new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)};
        }
    }

    @Test
    void jobMarksAndChargesEveryTenantOnItsOwn() throws SQLException {
        UUID a = overdue("acme");
        UUID b = overdue("beta");

        job.run(LocalDate.parse("2026-12-15"));

        String[] acme = state("acme", a);
        String[] beta = state("beta", b);
        assertThat(acme[0]).isEqualTo("OVERDUE");
        assertThat(beta[0]).isEqualTo("OVERDUE");
        assertThat(acme[3]).isEqualTo("acme");
        assertThat(beta[3]).isEqualTo("beta");
        assertThat(new java.math.BigDecimal(acme[1])).isPositive();
        assertThat(beta[1]).isEqualTo(acme[1]);
        assertThat(Integer.parseInt(beta[2])).isEqualTo(Integer.parseInt(acme[2])).isPositive();
        assertThat(state("beta", a)).as("acme's invoice stays invisible to beta").isNull();
    }

    @Test
    void secondRunAddsNothingInAnyTenant() throws SQLException {
        UUID a = overdue("acme");
        UUID b = overdue("beta");
        job.run(LocalDate.parse("2026-12-15"));
        String fees = state("acme", a)[1];
        job.run(LocalDate.parse("2026-12-15"));
        assertThat(state("acme", a)[1]).as("second run adds nothing").isEqualTo(fees);
        assertThat(state("beta", b)[1]).isEqualTo(fees);
    }
}
