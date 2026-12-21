package lab.erp.fleet.vehicle;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

@Service
@Transactional
class VehicleService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final VehicleRepository repo;
    private final Clock clock;

    VehicleService(VehicleRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    Vehicle register(VehicleRequest r) {
        try {
            // the unique constraint on vin is the source of truth, also for concurrent registrations
            return repo.saveAndFlush(new Vehicle(newId(), r, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            if (!(e.getCause() instanceof ConstraintViolationException c) || !"23505".equals(c.getSQLState())
                    || !"vehicle_tenant_vin_key".equals(c.getConstraintName())) {
                throw e;
            }
            throw problem(HttpStatus.CONFLICT, "A vehicle with VIN " + r.vin() + " is already registered");
        }
    }

    @Transactional(readOnly = true)
    Vehicle get(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw notFound("Vehicle not found", "/api/fleet/vehicles");
        }
        return repo.findById(uuid).orElseThrow(() -> notFound("Vehicle not found", "/api/fleet/vehicles"));
    }

    @Transactional(readOnly = true)
    VehiclePage list(VehicleStatus status, java.math.BigDecimal min, java.math.BigDecimal max, int page, int size) {
        var paging = PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        var result = repo.search(status, min, max, paging);
        return new VehiclePage(result.map(VehicleResponse::of).getContent(), page, size, result.getTotalElements());
    }

    Vehicle changeStatus(String id, VehicleStatus target, long version) {
        Vehicle v = getCurrent(id, version);
        if (!v.status.canMoveTo(target)) {
            throw problem(HttpStatus.CONFLICT, "Cannot move a vehicle from " + v.status + " to " + target);
        }
        v.status = target;
        return repo.saveAndFlush(v);
    }

    Vehicle recordMileage(String id, int km, long version) {
        Vehicle v = getCurrent(id, version);
        if (v.status == VehicleStatus.SOLD) {
            throw problem(HttpStatus.CONFLICT, "A SOLD vehicle takes no mileage readings");
        }
        if (km < v.mileageKm) {
            throw problem(HttpStatus.UNPROCESSABLE_CONTENT,
                    "Reading " + km + " km is below the current " + v.mileageKm + " km");
        }
        if (km == v.mileageKm) return v;
        v.mileageKm = km;
        return repo.saveAndFlush(v);
    }

    /** Lookup (404), then the stale-version check (409), the order the spec fixes. */
    private Vehicle getCurrent(String id, long version) {
        Vehicle v = get(id);
        if (v.version != version) {
            throw problem(HttpStatus.CONFLICT,
                    "Vehicle is at version " + v.version + ", the request had " + version + ". Reload and retry");
        }
        return v;
    }

    static ErrorResponseException problem(HttpStatus status, String detail) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
    }

    /** A 404 without the id; the explicit instance stops Spring from filling in the request path. */
    static ErrorResponseException notFound(String detail, String collection) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail);
        pd.setInstance(URI.create(collection));
        return new ErrorResponseException(HttpStatus.NOT_FOUND, pd, null);
    }

    /** UUID v7: 48-bit millisecond timestamp, then random bits, so ids sort by time. */
    private UUID newId() {
        long ms = clock.millis();
        long msb = (ms << 16) | 0x7000 | RANDOM.nextInt(0x1000);
        long lsb = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }
}
