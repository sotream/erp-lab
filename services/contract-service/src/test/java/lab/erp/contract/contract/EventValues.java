package lab.erp.contract.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Every value of a contract event is an id, a time, a date, the type or the tenant, so no name, amount or VIN can be in
 * it. Checked per field: a substring search over the raw JSON hits random UUIDs and timestamps by chance.
 */
final class EventValues {

    private EventValues() {}

    static void assertOnlyIdsAndDates(JsonNode event, String type) {
        for (String field : event.propertyNames()) {
            String value = event.get(field).asString();
            if (field.equals("type")) assertThat(value).isEqualTo(type);
            else if (field.equals("tenantId")) assertThat(value).isEqualTo("acme");
            else if (field.equals("occurredAt")) Instant.parse(value);
            else if (field.endsWith("Date")) LocalDate.parse(value);
            else if (field.endsWith("Id")) assertThat(UUID.fromString(value)).hasToString(value);
            else fail("unexpected event field " + field);
        }
    }
}
