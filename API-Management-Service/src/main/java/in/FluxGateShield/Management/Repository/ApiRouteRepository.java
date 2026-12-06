package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.ApiRoutes;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApiRouteRepository
        extends JpaRepository<ApiRoutes, Long> {

    /// yaha organization ke andar duplicate Route ID check kar rhe hai
    boolean existsByOrganizationIdAndRouteId(Long organizationId,
                                             String routeId);

    /// yaha organization ke saare API routes fetch karn rhe hai
    List<ApiRoutes> findAllByOrganizationId(Long organizationId);

    /// Organization verify karke particular route fetch kar rhe hai
    Optional<ApiRoutes> findByIdAndOrganizationId(Long id,
                                                  Long organizationId);

    List<ApiRoutes> findAllByActiveTrueAndOrganizationStatus(
            OrganizationStatus status
    );
}