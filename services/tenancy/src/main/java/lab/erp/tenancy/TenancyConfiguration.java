package lab.erp.tenancy;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Opt in with {@code @Import(TenancyConfiguration.class)}. Needs JPA. Gives the service a transaction manager that
 * sets the Postgres tenant setting, and a Hibernate resolver for {@code @TenantId} entities (queries get
 * {@code tenant_id = ?}, inserts get the tenant). With no tenant the resolver answers {@link #NONE}, which matches
 * no row and fails the row-level-security check on insert.
 */
@Configuration(proxyBeanMethods = false)
public class TenancyConfiguration {

    /** Not a valid tenant id, so no row has it. */
    static final String NONE = "-";

    @Bean
    PlatformTransactionManager transactionManager(EntityManagerFactory emf) {
        return new TenantTransactionManager(emf);
    }

    @Bean
    HibernatePropertiesCustomizer tenantResolverCustomizer() {
        return props -> props.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, new CurrentTenantIdentifierResolver<String>() {
            @Override
            public String resolveCurrentTenantIdentifier() {
                return TenantContext.current().orElse(NONE);
            }

            @Override
            public boolean validateExistingCurrentSessions() {
                return true;
            }
        });
    }
}
