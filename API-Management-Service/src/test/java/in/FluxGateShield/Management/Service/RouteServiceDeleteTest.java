package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Entity.ApiRoutes;
import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Event.GatewayConfigurationEventService;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ApiRouteRepository;
import in.FluxGateShield.Management.Repository.ControlPlaneAuditRecordRepository;
import in.FluxGateShield.Management.Repository.RouteConfigurationVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Route deletion must not violate FK fk_route_version_route: the route's version rows are removed
 * BEFORE the route, and no new "DELETED" version row (which references the route) is written.
 * Mocks only - the real FK behaviour is covered by the integration test plan (group C).
 */
class RouteServiceDeleteTest {

    private final ApiRouteRepository routes = mock(ApiRouteRepository.class);
    private final TenantContextService tenant = mock(TenantContextService.class);
    private final RouteConfigurationVersionRepository versions = mock(RouteConfigurationVersionRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final GatewayConfigurationEventService events = mock(GatewayConfigurationEventService.class);

    private final RouteService service = new RouteService(routes, tenant, null, versions, audit,
            mock(ControlPlaneAuditRecordRepository.class), events, mock(RoutePolicyValidator.class));

    private ApiRoutes route;

    @BeforeEach
    void setUp() {
        Organization organization = new Organization();
        organization.setId(7L);
        when(tenant.getOrganization()).thenReturn(organization);

        route = new ApiRoutes();
        route.setId(42L);
        route.setRouteId("orders-v1");
        route.setOrganization(organization);
        route.setConfigurationVersion(3L);
    }

    @Test
    void deletesVersionRowsBeforeTheRouteAndPublishesTheChange() {
        when(routes.findByIdAndOrganizationId(42L, 7L)).thenReturn(Optional.of(route));

        service.delete(42L);

        InOrder order = inOrder(versions, routes);
        order.verify(versions).deleteByOrganizationIdAndRouteId(7L, "orders-v1");
        order.verify(routes).delete(route);
        verify(versions, never()).save(any());
        verify(events).publish("DELETED", 7L, "orders-v1", 4L);
    }

    @Test
    void routeOfAnotherOrganizationIsNotFoundAndNothingIsDeleted() {
        when(routes.findByIdAndOrganizationId(42L, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(42L)).isInstanceOf(ApiException.class).hasMessage("Route not found");
        verify(versions, never()).deleteByOrganizationIdAndRouteId(anyLong(), anyString());
        verify(routes, never()).delete(any(ApiRoutes.class));
    }
}
