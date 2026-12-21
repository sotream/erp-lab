package lab.erp.fleet.vehicle;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface VehicleRepository extends JpaRepository<Vehicle, UUID> {

    @Query("select v from Vehicle v where (:status is null or v.status = :status)"
            + " and (:min is null or v.listPrice >= :min) and (:max is null or v.listPrice <= :max)")
    Page<Vehicle> search(@Param("status") VehicleStatus status, @Param("min") BigDecimal min,
            @Param("max") BigDecimal max, Pageable pageable);
}
