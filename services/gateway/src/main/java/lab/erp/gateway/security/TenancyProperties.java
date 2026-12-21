package lab.erp.gateway.security;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Known tenants, id to display name (ADR 0023). A token whose tenant_id is not a key here is refused. */
@ConfigurationProperties("erp.tenancy")
record TenancyProperties(Map<String, String> tenants) {

    TenancyProperties {
        tenants = tenants == null ? Map.of() : Map.copyOf(tenants);
    }
}
