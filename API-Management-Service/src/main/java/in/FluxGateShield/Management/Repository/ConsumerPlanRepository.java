package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.ConsumerPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConsumerPlanRepository extends JpaRepository<ConsumerPlan, Long> {

    List<ConsumerPlan> findAllByOrganizationIdOrderByNameAsc(Long organizationId);

    Optional<ConsumerPlan> findByIdAndOrganizationId(Long id, Long organizationId);

    boolean existsByOrganizationIdAndNameIgnoreCase(Long organizationId, String name);
}
