package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.ApiConsumer;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApiConsumerRepository extends JpaRepository<ApiConsumer, Long> {

    List<ApiConsumer> findAllByOrganizationIdOrderByNameAsc(Long organizationId);

    Optional<ApiConsumer> findByIdAndOrganizationId(Long id, Long organizationId);

    boolean existsByOrganizationIdAndNameIgnoreCase(Long organizationId, String name);

    Optional<ApiConsumer> findByOrganizationIdAndJwtClientId(Long organizationId, String jwtClientId);

    boolean existsByPlanId(Long planId);

    /** For the gateway: every enabled consumer of every ACTIVE organization. */
    List<ApiConsumer> findAllByEnabledTrueAndOrganizationStatus(OrganizationStatus status);
}
