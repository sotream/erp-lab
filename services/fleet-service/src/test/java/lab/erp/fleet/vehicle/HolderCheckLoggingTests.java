package lab.erp.fleet.vehicle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lab.erp.fleet.TestcontainersConfiguration;
import lab.erp.fleet.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Task 6.4: a vehicle_holder_check violation must not leak the VIN (Postgres "Failing row" text) into the logs. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestJwt.Config.class, VehicleApiTests.FixedClockConfig.class})
@ExtendWith(OutputCaptureExtension.class)
class HolderCheckLoggingTests {

    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;

    @Test
    void holderCheckViolationLogsNoVin(CapturedOutput log) {
        String vin = "TST%014d".formatted(ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        UUID id = UUID.randomUUID();
        jdbc.update("insert into vehicle (id, vin, make, model, year, list_price, mileage_km, status, version, created_at) "
                + "values (?, ?, 'Volkswagen', 'Golf', 2024, 28990.00, 12, 'IN_STOCK', 0, now())", id, vin);

        // LEASED without a contract_id violates vehicle_holder_check; goes through Hibernate like the real path
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                em.createNativeQuery("update vehicle set status = 'LEASED', lease_start_km = 12, lease_prior_km = 0, lease_list_price = 28990.00 where id = :id")
                        .setParameter("id", id).executeUpdate()))
                .hasStackTraceContaining("vehicle_holder_check");

        assertThat(log.getAll()).doesNotContain(vin);
    }
}
