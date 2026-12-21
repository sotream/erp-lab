package lab.erp.tenancy;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Session;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tells Postgres the tenant at the start of every transaction: {@code set_config('app.tenant_id', tenant, true)}.
 * The third argument makes it transaction-local, so the value is gone at commit or rollback and can never stay on a
 * pooled connection. The row-level security policies read this setting. Without a tenant nothing is set and the
 * policies show no rows.
 */
public class TenantTransactionManager extends JpaTransactionManager {

    public static final String SETTING = "app.tenant_id";

    public TenantTransactionManager(EntityManagerFactory emf) {
        super(emf);
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        TenantContext.current().ifPresent(tenant -> {
            var holder = (EntityManagerHolder) TransactionSynchronizationManager.getResource(obtainEntityManagerFactory());
            holder.getEntityManager().unwrap(Session.class).doWork(connection -> {
                try (var s = connection.prepareStatement("select set_config('" + SETTING + "', ?, true)")) {
                    s.setString(1, tenant);
                    s.execute();
                }
            });
        });
    }
}
