package lab.erp.fleet.vehicle;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import lab.erp.fleet.messaging.Outbox;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Records and reads return inspections (design D5). The vehicle stays LEASED; the close releases it. */
@Service
@Transactional
class VehicleReturns {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final RowMapper<ReturnResponse> ROW = (rs, i) -> {
        int start = rs.getInt("start_km");
        int odometer = rs.getInt("odometer_km");
        Timestamp completed = rs.getTimestamp("completed_at");
        return new ReturnResponse(rs.getObject("id", UUID.class), rs.getObject("vehicle_id", UUID.class),
                rs.getObject("contract_id", UUID.class), rs.getObject("return_date", LocalDate.class), start, odometer,
                odometer - start, rs.getInt("prior_km"), List.of(), rs.getBigDecimal("damages_total"), rs.getString("status"),
                rs.getString("recorded_by"), rs.getTimestamp("recorded_at").toInstant(),
                completed == null ? null : completed.toInstant());
    };

    private final VehicleRepository repo;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Outbox outbox;

    VehicleReturns(VehicleRepository repo, JdbcTemplate jdbc, Clock clock, Outbox outbox) {
        this.repo = repo;
        this.jdbc = jdbc;
        this.clock = clock;
        this.outbox = outbox;
    }

    /** Checks in the order of the spec: 404, stale version, LEASED, open return, lease start, odometer. */
    ReturnResponse record(String id, ReturnRequest r, String user) {
        Vehicle v = parse(id).flatMap(repo::findById)
                .orElseThrow(() -> VehicleService.notFound("Vehicle not found", "/api/fleet/vehicles"));
        if (!v.version.equals(r.version())) {
            throw VehicleService.problem(HttpStatus.CONFLICT,
                    "Vehicle is at version " + v.version + ", the request had " + r.version() + ". Reload and retry");
        }
        if (v.status != VehicleStatus.LEASED) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "Only a LEASED vehicle can be returned");
        }
        if (v.returnId != null) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "A return is already recorded for this lease");
        }
        LocalDate today = clock.instant().atZone(BERLIN).toLocalDate();
        if (v.leaseStartDate != null && today.isBefore(v.leaseStartDate)) {
            throw VehicleService.problem(HttpStatus.CONFLICT,
                    "The lease starts on " + v.leaseStartDate + ". A return is possible from that day.");
        }
        int km = r.odometerKm();
        if (km < v.mileageKm) {
            throw VehicleService.problem(HttpStatus.UNPROCESSABLE_CONTENT,
                    "Reading " + km + " km is below the current " + v.mileageKm + " km");
        }
        // Version bump in SQL even when the mileage is unchanged, so a stale UI always gets 409; it also serializes
        // two parallel requests (the loser updates 0 rows).
        if (jdbc.update("update vehicle set mileage_km = ?, version = version + 1 where id = ? and version = ?",
                km, v.id, v.version) == 0) {
            throw VehicleService.problem(HttpStatus.CONFLICT, "Vehicle was changed by someone else. Reload and retry");
        }
        UUID returnId = UUID.randomUUID();
        BigDecimal total = r.damages().stream().map(d -> d.amount().setScale(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        Timestamp now = Timestamp.from(clock.instant());
        try {
            jdbc.update("insert into vehicle_return (id, vehicle_id, contract_id, return_date, start_km, odometer_km,"
                            + " prior_km, damages_total, status, recorded_by, recorded_at) values (?, ?, ?, ?, ?, ?, ?, ?, 'RECORDED', ?, ?)",
                    returnId, v.id, v.contractId, today, v.leaseStartKm, km, v.leasePriorKm, total, user, now);
        } catch (DataIntegrityViolationException e) { // unique contract_id: this contract already has a return
            if (!(e.getCause() instanceof java.sql.SQLException s && "23505".equals(s.getSQLState()))) throw e;
            throw VehicleService.problem(HttpStatus.CONFLICT, "A return is already recorded for this lease");
        }
        for (int i = 0; i < r.damages().size(); i++) {
            DamageLine d = r.damages().get(i);
            jdbc.update("insert into vehicle_return_damage (return_id, position, description, amount) values (?, ?, ?, ?)",
                    returnId, i, d.description(), d.amount().setScale(2));
        }
        outbox.reply("VehicleReturned", v.contractId, v.id, null, returnId);
        return get(returnId.toString());
    }

    @Transactional(readOnly = true)
    ReturnResponse get(String id) {
        try {
            ReturnResponse head = jdbc.queryForObject("select * from vehicle_return where id = ?", ROW,
                    parse(id).orElseThrow(() -> new EmptyResultDataAccessException(1)));
            List<DamageLine> lines = jdbc.query("select description, amount from vehicle_return_damage "
                    + "where return_id = ? order by position", (rs, i) -> new DamageLine(rs.getString(1), rs.getBigDecimal(2)),
                    head.id());
            return new ReturnResponse(head.id(), head.vehicleId(), head.contractId(), head.returnDate(), head.startKm(),
                    head.odometerKm(), head.kmDriven(), head.priorKm(), lines, head.damagesTotal(), head.status(), head.recordedBy(),
                    head.recordedAt(), head.completedAt());
        } catch (EmptyResultDataAccessException e) {
            throw VehicleService.notFound("Return not found", "/api/fleet/returns");
        }
    }

    private static java.util.Optional<UUID> parse(String id) {
        try {
            return java.util.Optional.of(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty();
        }
    }
}
