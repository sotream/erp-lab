package lab.erp.contract.contract;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

interface ContractRepository extends JpaRepository<Contract, UUID> {

    boolean existsByApplicationIdAndStatusNot(UUID applicationId, ContractStatus status);

    @Query("""
            select c from Contract c
            where (:status is null or c.status = :status)
              and (:customerId is null or c.customerId = :customerId)
              and (:applicationId is null or c.applicationId = :applicationId)
            order by c.createdAt desc, c.id asc""")
    Page<Contract> find(@Param("status") ContractStatus status, @Param("customerId") UUID customerId,
                        @Param("applicationId") UUID applicationId, Pageable page);
}
