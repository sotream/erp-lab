package lab.erp.billing.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import lab.erp.billing.SettableClockConfig;
import lab.erp.billing.TestcontainersConfiguration;
import lab.erp.billing.security.TestJwt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Spec tenant-events: a contract event is handled as the tenant in it and in no other. Strict: no default tenant. */
@SpringBootTest(properties = "erp.test.strict-rls=true")
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, SettableClockConfig.class})
class TenantEventTests {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("CONTRACT_SERVICE_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_INTERNAL_URL", () -> "http://localhost:1");
        r.add("KEYCLOAK_PUBLIC_URL", () -> "http://localhost:8180");
        r.add("ERP_BILLING_CLIENT_SECRET", () -> "test-billing-secret");
        r.add("erp.billing.job.cron", () -> "-");
    }

    @Autowired KafkaTemplate<String, String> kafka;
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
                for (String t : new String[] {"credit_note", "credit_balance", "late_fee", "invoice_payment", "invoice",
                        "processed_event"}) {
                    c.createStatement().executeUpdate("delete from " + t);
                }
                c.commit();
            }
        }
    }

    void scheduled(String tenant, UUID contract) throws SQLException {
        try (Connection c = owner(tenant)) {
            c.createStatement().executeUpdate("insert into invoice (id, contract_id, customer_id, customer_name, installment,"
                    + " installments, issue_date, due_date, amount, status, created_at, version) values ('" + UUID.randomUUID()
                    + "', '" + contract + "', '" + UUID.randomUUID() + "', 'Olena Koval', 1, 12, date '2027-01-01',"
                    + " date '2027-01-31', 316.67, 'SCHEDULED', now(), 0)");
            c.commit();
        }
    }

    String status(String tenant, UUID contract) throws SQLException {
        try (Connection c = owner(tenant); var rs = c.createStatement()
                .executeQuery("select status from invoice where contract_id = '" + contract + "'")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    void cancel(UUID contract, String tenant) {
        kafka.send("contract.contract-events", contract.toString(), "{\"eventId\":\"" + UUID.randomUUID()
                + "\",\"type\":\"ContractCancelled\",\"occurredAt\":\"2027-01-05T10:00:00Z\","
                + (tenant == null ? "" : "\"tenantId\":\"" + tenant + "\",") + "\"contractId\":\"" + contract + "\"}");
    }

    @Test
    void eventVoidsOnlyInvoicesOfItsOwnTenant() throws Exception {
        UUID contract = UUID.randomUUID();
        scheduled("beta", contract);

        cancel(contract, "acme"); // wrong tenant: finds nothing
        cancel(contract, null);    // no tenant: skipped
        cancel(contract, "BETA");  // malformed: skipped
        cancel(UUID.randomUUID(), "beta"); // marker: events are handled in order
        Thread.sleep(3000);
        assertThat(status("beta", contract)).isEqualTo("SCHEDULED");

        cancel(contract, "beta");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(status("beta", contract)).isEqualTo("VOID"));
        try (Connection c = owner("beta"); var rs = c.createStatement()
                .executeQuery("select count(*) from processed_event where tenant_id = 'beta'")) {
            rs.next();
            assertThat(rs.getLong(1)).isGreaterThanOrEqualTo(1);
        }
    }
}
