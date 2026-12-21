package lab.erp.gateway.security;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads realm_access.roles and keeps only the erp-lab roles (drops default-roles-*, offline_access, ...). */
final class ErpRoles {

    static final Set<String> KNOWN = Set.of("sales", "credit-officer", "fleet-manager", "accountant", "admin");

    static List<String> of(Map<String, Object> claims) {
        if (claims.get("realm_access") instanceof Map<?, ?> access && access.get("roles") instanceof List<?> roles) {
            return roles.stream().map(String::valueOf).filter(KNOWN::contains).sorted().toList();
        }
        return List.of();
    }

    private ErpRoles() {}
}
