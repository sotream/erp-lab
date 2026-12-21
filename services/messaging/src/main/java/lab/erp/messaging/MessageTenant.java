package lab.erp.messaging;

import lab.erp.tenancy.TenantContext;
import tools.jackson.databind.json.JsonMapper;

/** Reads the tenant of a message (spec tenant-events). */
public final class MessageTenant {

    /** The {@code tenantId} of the JSON message, or null when it is missing, malformed or the message is not JSON. */
    public static String of(JsonMapper json, String message) {
        try {
            String tenant = json.readTree(message).path("tenantId").asString(null);
            return TenantContext.isValid(tenant) ? tenant : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private MessageTenant() {}
}
