package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.Client.ManagementApiClient;
import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** AUD-6: a failed refresh (e.g. null body from Management) keeps the previous routes; a real [] empties the registry. */
class GatewayConfigurationLoaderTest {

    private final ManagementApiClient client = mock(ManagementApiClient.class);
    private final RouteRegistry registry = new RouteRegistry();
    private final GatewayConfigurationLoader loader = new GatewayConfigurationLoader(client, registry, mock(ConsumerRegistry.class));

    @Test
    void failedRefreshKeepsTheLastGoodRoutes() {
        when(client.fetchActiveRoutes()).thenReturn(List.of(route("r1"), route("r2")));
        when(client.fetchConsumers()).thenReturn(List.of());
        assertTrue(loader.refresh("startup"));
        assertEquals(2, registry.size());
        assertNotNull(loader.getLastSuccessfulRefresh());

        when(client.fetchActiveRoutes()).thenThrow(new IllegalStateException("Management returned no route list (empty or null response body)"));
        assertFalse(loader.refresh("scheduled"));
        assertEquals(2, registry.size(), "previous routes must be kept");
    }

    @Test
    void realEmptyListEmptiesTheRegistry() {
        when(client.fetchActiveRoutes()).thenReturn(List.of(route("r1")));
        when(client.fetchConsumers()).thenReturn(List.of());
        loader.refresh("startup");
        assertEquals(1, registry.size());

        when(client.fetchActiveRoutes()).thenReturn(List.of());
        assertTrue(loader.refresh("kafka-event"));
        assertEquals(0, registry.size());
    }

    private static GatewayRoute route(String id) {
        GatewayRoute route = new GatewayRoute();
        route.setRouteId(id);
        route.setOrganizationId(6L);
        route.setPathPattern("/acme/" + id + "/**");
        route.setTargetBaseUrl("https://93.184.216.34");
        route.setActive(true);
        route.setAllowedMethods(Set.of("GET"));
        return route;
    }
}
