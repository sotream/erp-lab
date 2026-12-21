package lab.erp.fleet.vehicle;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reserve and release for a holder contract; knows nothing of contract states or messaging (design D2, D6). */
@Component
public class VehicleReservations {

    public enum Outcome { RESERVED, NOT_FOUND, NOT_IN_STOCK }

    public enum SaleOutcome { SOLD, NOT_FOUND, NOT_HELD, RETURNED }

    private final VehicleRepository repo;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    VehicleReservations(VehicleRepository repo, JdbcTemplate jdbc, Clock clock) {
        this.repo = repo;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Joins the caller's transaction; a lost @Version race throws and the caller retries. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome reserve(UUID contractId, UUID vehicleId, LocalDate startDate) {
        Vehicle v = repo.findById(vehicleId).orElse(null);
        if (v == null) {
            return Outcome.NOT_FOUND;
        }
        boolean holder = v.status == VehicleStatus.LEASED && contractId.equals(v.contractId);
        if (!holder && Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from vehicle_swap "
                + "where contract_id = ? and old_vehicle_id = ?)", Boolean.class, contractId, vehicleId))) {
            return Outcome.NOT_IN_STOCK; // this lease swapped the car out
        }
        if (v.status == VehicleStatus.IN_STOCK) {
            v.status = VehicleStatus.LEASED;
            v.contractId = contractId;
            v.leaseStartDate = startDate;
            v.leaseStartKm = v.mileageKm;
            v.leasePriorKm = 0;
            v.leaseListPrice = v.listPrice;
            repo.saveAndFlush(v);
            return Outcome.RESERVED;
        }
        return holder ? Outcome.RESERVED : Outcome.NOT_IN_STOCK;
    }

    /** Sells the held car for a buyout; a repeat for the same contract answers SOLD without an update. A lost @Version race throws. */
    @Transactional(propagation = Propagation.MANDATORY)
    public SaleOutcome sell(UUID contractId, UUID vehicleId, LocalDate buyoutDate) {
        Vehicle v = repo.findById(vehicleId).orElse(null);
        if (v == null) {
            return SaleOutcome.NOT_FOUND;
        }
        if (v.status == VehicleStatus.SOLD && contractId.equals(v.soldContractId)) {
            return SaleOutcome.SOLD;
        }
        if (v.status != VehicleStatus.LEASED || !contractId.equals(v.contractId)) {
            return SaleOutcome.NOT_HELD;
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from vehicle_return "
                + "where contract_id = ? and status = 'RECORDED')", Boolean.class, contractId))) {
            return SaleOutcome.RETURNED;
        }
        v.status = VehicleStatus.SOLD;
        v.contractId = null;
        v.leaseStartDate = null;
        v.leaseStartKm = null;
        v.leasePriorKm = null;
        v.leaseListPrice = null;
        v.soldContractId = contractId;
        v.soldOn = buyoutDate;
        repo.saveAndFlush(v);
        return SaleOutcome.SOLD;
    }

    /** Only the holder releases; anything else is a no-op. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID contractId, UUID vehicleId) {
        Vehicle v = repo.findById(vehicleId).orElse(null);
        if (v != null && v.status == VehicleStatus.LEASED && contractId.equals(v.contractId)) {
            // a car with an open return goes where its inspection says; a cancel or compensation stays IN_STOCK
            Integer lines = jdbc.query("select (select count(*) from vehicle_return_damage d where d.return_id = r.id)"
                    + " from vehicle_return r where r.contract_id = ? and r.status = 'RECORDED'",
                    rs -> rs.next() ? rs.getInt(1) : null, contractId);
            v.status = lines == null ? VehicleStatus.IN_STOCK : VehicleStatus.afterInspection(lines);
            v.contractId = null;
            v.leaseStartDate = null;
            v.leaseStartKm = null;
            v.leasePriorKm = null;
            v.leaseListPrice = null;
            repo.saveAndFlush(v);
            jdbc.update("update vehicle_return set status = 'COMPLETED', completed_at = ? "
                    + "where contract_id = ? and status = 'RECORDED'", Timestamp.from(clock.instant()), contractId);
        }
    }
}
