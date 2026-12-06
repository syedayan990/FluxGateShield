package in.FluxGateShield.Management.Repository;

import in.FluxGateShield.Management.Entity.RouteConfigurationVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.awt.*;
import java.util.List;

public interface RouteConfigurationVersionRepository extends JpaRepository<RouteConfigurationVersion, Long> {

    List<RouteConfigurationVersion> findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(
            Long organizationId, String routeId
    );

    /** Used by RouteService.delete(): the FK to api_routes would otherwise block deleting the route. */
    long deleteByOrganizationIdAndRouteId(Long organizationId, String routeId);
}
