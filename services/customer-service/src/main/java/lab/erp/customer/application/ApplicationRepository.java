package lab.erp.customer.application;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ApplicationRepository extends JpaRepository<Application, UUID> {

    @Query("""
            select a from Application a
            where (:status is null or a.status = :status) and (:customerId is null or a.customerId = :customerId)""")
    Page<Application> find(ApplicationStatus status, UUID customerId, Pageable pageable);
}
