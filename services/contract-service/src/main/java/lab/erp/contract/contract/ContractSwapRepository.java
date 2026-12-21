package lab.erp.contract.contract;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ContractSwapRepository extends JpaRepository<ContractVehicleSwap, UUID> {

    Optional<ContractVehicleSwap> findFirstByContractIdOrderBySwappedAtDesc(UUID contractId);
}
