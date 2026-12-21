package lab.erp.fleet.vehicle;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lab.erp.fleet.messaging.Outbox;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

/** Swaps the vehicle of an active lease and reads swaps (design D2 to D6). Never logs damage text or amounts. */
@Service
@Transactional
class VehicleSwaps {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final int MAX_LEASE_KM = 2_000_000;
    private static final RowMapper<SwapResponse> ROW = (rs, i) -> {
        int start = rs.getInt("start_km");
        int odometer = rs.getInt("odometer_km");
        return new SwapResponse(rs.getObject("id", UUID.class), rs.getObject("contract_id", UUID.class),
                rs.getObject("old_vehicle_id", UUID.class), rs.getObject("new_vehicle_id", UUID.class),
                rs.getObject("swap_date", LocalDate.class), start, odometer, odometer - start, rs.getInt("prior_km"),
                rs.getInt("new_start_km"), List.of(), rs.getBigDecimal("damages_total"),
                rs.getString("old_vehicle_status"), rs.getString("recorded_by"),
                rs.getTimestamp("recorded_at").toInstant());
    };

    private final VehicleRepository repo;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Outbox outbox;

    VehicleSwaps(VehicleRepository repo, JdbcTemplate jdbc, Clock clock, Outbox outbox) {
        this.repo = repo;
        this.jdbc = jdbc;
        this.clock = clock;
        this.outbox = outbox;
    }

    /** Checks in the order of the spec; the first failure wins and nothing is written before the last check. */
    SwapResponse record(String id, SwapRequest r, String user) {
        Vehicle v = parse(id).flatMap(repo::findById)
                .orElseThrow(() -> VehicleService.notFound("Vehicle not found", "/api/fleet/vehicles"));
        if (!v.version.equals(r.version())) {
            throw VehicleService.problem(HttpStatus.CONFLICT,
                    "Vehicle is at version " + v.version + ", the request had " + r.version() + ". Reload and retry");
        }
        if (v.status != VehicleStatus.LEASED) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "Only a LEASED vehicle can be swapped");
        }
        if (v.returnId != null) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "A return is already recorded for this lease");
        }
        LocalDate today = clock.instant().atZone(BERLIN).toLocalDate();
        if (v.leaseStartDate != null && today.isBefore(v.leaseStartDate)) {
            throw VehicleService.problem(HttpStatus.CONFLICT,
                    "The lease starts on " + v.leaseStartDate + ". A swap is possible from that day.");
        }
        Vehicle n = r.replacementVehicleId().equals(v.id) ? null : repo.findById(r.replacementVehicleId()).orElse(null);
        if (n == null) {
            throw unprocessable("replacementVehicleId", "The replacement must be another existing vehicle");
        }
        if (n.status != VehicleStatus.IN_STOCK) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "The replacement vehicle is not in stock");
        }
        // |new - lease| * 10 <= lease, exact; the message states the same band in cents (lower up, upper down)
        BigDecimal lease = v.leaseListPrice;
        if (n.listPrice.subtract(lease).abs().multiply(BigDecimal.TEN).compareTo(lease) > 0) {
            throw unprocessable("replacementVehicleId", "The replacement's list price must be between "
                    + lease.multiply(new BigDecimal("0.9")).setScale(2, RoundingMode.CEILING) + " and "
                    + lease.multiply(new BigDecimal("1.1")).setScale(2, RoundingMode.FLOOR));
        }
        int km = r.odometerKm();
        if (km < v.mileageKm) {
            throw unprocessable("odometerKm", "Reading " + km + " km is below the current " + v.mileageKm + " km");
        }
        long leaseKm = (long) v.leasePriorKm + km - v.leaseStartKm;
        if (leaseKm > MAX_LEASE_KM) {
            throw unprocessable("odometerKm", "The lease would exceed " + MAX_LEASE_KM + " km");
        }

        BigDecimal total = r.damages().stream().map(d -> d.amount().setScale(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        VehicleStatus oldStatus = VehicleStatus.afterInspection(r.damages().size());
        // old car first, replacement second; zero rows on either means a concurrent writer won: 409 and rollback
        if (jdbc.update("update vehicle set status = ?, contract_id = null, lease_start_date = null, lease_start_km = null,"
                + " lease_prior_km = null, lease_list_price = null, mileage_km = ?, version = version + 1 where id = ? and version = ?",
                oldStatus.name(), km, v.id, v.version) == 0) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "Vehicle was changed by someone else. Reload and retry");
        }
        if (jdbc.update("update vehicle set status = 'LEASED', contract_id = ?, lease_start_date = ?,"
                + " lease_start_km = mileage_km, lease_prior_km = ?, lease_list_price = ?, version = version + 1"
                + " where id = ? and status = 'IN_STOCK' and version = ?",
                v.contractId, v.leaseStartDate, (int) leaseKm, lease, n.id, n.version) == 0) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "The replacement vehicle is not in stock");
        }
        UUID swapId = UUID.randomUUID();
        jdbc.update("insert into vehicle_swap (id, contract_id, old_vehicle_id, new_vehicle_id, swap_date, start_km,"
                + " odometer_km, prior_km, new_start_km, damages_total, old_vehicle_status, recorded_by, recorded_at)"
                + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                swapId, v.contractId, v.id, n.id, today, v.leaseStartKm, km, v.leasePriorKm, n.mileageKm, total,
                oldStatus.name(), user, Timestamp.from(clock.instant()));
        for (int i = 0; i < r.damages().size(); i++) {
            DamageLine d = r.damages().get(i);
            jdbc.update("insert into vehicle_swap_damage (swap_id, position, description, amount) values (?, ?, ?, ?)",
                    swapId, i, d.description(), d.amount().setScale(2));
        }
        outbox.swapped(v.contractId, v.id, swapId, n.id, n.vin, n.make, n.model, today, km, n.mileageKm);
        return get(swapId.toString());
    }

    @Transactional(readOnly = true)
    SwapResponse get(String id) {
        try {
            SwapResponse h = jdbc.queryForObject("select * from vehicle_swap where id = ?", ROW,
                    parse(id).orElseThrow(() -> new EmptyResultDataAccessException(1)));
            List<DamageLine> lines = jdbc.query("select description, amount from vehicle_swap_damage "
                    + "where swap_id = ? order by position",
                    (rs, i) -> new DamageLine(rs.getString(1), rs.getBigDecimal(2)), h.id());
            return new SwapResponse(h.id(), h.contractId(), h.oldVehicleId(), h.newVehicleId(), h.swapDate(), h.startKm(),
                    h.odometerKm(), h.kmDriven(), h.priorKm(), h.newStartKm(), lines, h.damagesTotal(),
                    h.oldVehicleStatus(), h.recordedBy(), h.recordedAt());
        } catch (EmptyResultDataAccessException e) {
            throw VehicleService.notFound("Swap not found", "/api/fleet/swaps");
        }
    }

    private static ErrorResponseException unprocessable(String field, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, detail);
        p.setProperty("errors", List.of(Map.of("field", field, "message", detail)));
        return new ErrorResponseException(HttpStatus.UNPROCESSABLE_CONTENT, p, null);
    }

    private static Optional<UUID> parse(String id) {
        try {
            return Optional.of(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
