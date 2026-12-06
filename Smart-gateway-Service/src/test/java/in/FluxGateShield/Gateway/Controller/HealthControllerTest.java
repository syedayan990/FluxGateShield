package in.FluxGateShield.Gateway.Controller;

import in.FluxGateShield.Gateway.DTOs.ResponseDto.HealthResponse;
import in.FluxGateShield.Gateway.Policy.CircuitBreakerRegistry;
import in.FluxGateShield.Gateway.Policy.UpstreamHealthRegistry;
import in.FluxGateShield.Gateway.Service.GatewayConfigurationLoader;
import in.FluxGateShield.Gateway.Service.RouteRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** AUD-4: /health is DOWN (503) until the first successful configuration refresh, then UP - independent of the route count. */
class HealthControllerTest {

    private final RouteRegistry routes = mock(RouteRegistry.class);
    private final GatewayConfigurationLoader loader = mock(GatewayConfigurationLoader.class);
    private final HealthController controller = new HealthController("Smart Gateway service", "desc", routes, loader,
            mock(UpstreamHealthRegistry.class), mock(CircuitBreakerRegistry.class));

    @Test
    void downWith503BeforeTheFirstSuccessfulRefresh() {
        when(loader.getLastSuccessfulRefresh()).thenReturn(null);
        when(routes.size()).thenReturn(0);

        ResponseEntity<HealthResponse> response = controller.health();

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("DOWN", response.getBody().getHealthStatus());
        assertEquals("Smart Gateway service", response.getBody().getServiceName());
        assertEquals(0, response.getBody().getRoutesLoaded());
        assertNull(response.getBody().getLastConfigRefresh());
    }

    @Test
    void upAfterASuccessfulRefreshEvenWithZeroRoutes() {
        Instant refreshed = Instant.parse("2026-12-07T01:00:00Z");
        when(loader.getLastSuccessfulRefresh()).thenReturn(refreshed);
        when(routes.size()).thenReturn(0);   // an organization without routes is a valid configuration

        ResponseEntity<HealthResponse> response = controller.health();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("UP", response.getBody().getHealthStatus());
        assertEquals(refreshed, response.getBody().getLastConfigRefresh());
    }

    @Test
    void staysUpWithRoutesAfterRefresh() {
        when(loader.getLastSuccessfulRefresh()).thenReturn(Instant.now());
        when(routes.size()).thenReturn(5);

        ResponseEntity<HealthResponse> response = controller.health();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(5, response.getBody().getRoutesLoaded());
    }
}
