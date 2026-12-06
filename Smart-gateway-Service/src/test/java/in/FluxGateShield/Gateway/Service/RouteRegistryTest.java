package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Model.CompiledRoute;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouteRegistryTest {

    private static GatewayRoute route(String routeId, String pattern) {
        GatewayRoute route = new GatewayRoute();
        route.setRouteId(routeId);
        route.setPathPattern(pattern);
        return route;
    }

    @Test
    void mostSpecificRouteWins() {
        RouteRegistry registry = new RouteRegistry();
        registry.replaceAll(List.of(route("all", "/acme/**"), route("orders", "/acme/orders/**")));

        Optional<CompiledRoute> match = registry.find("/acme/orders/5");

        assertTrue(match.isPresent());
        assertEquals("orders", match.get().getGatewayRoute().getRouteId());
    }

    @Test
    void catchAllPrefixIsRemoved() {
        RouteRegistry registry = new RouteRegistry();
        registry.replaceAll(List.of(route("orders", "/acme/orders/**")));

        assertEquals("/acme/orders", registry.find("/acme/orders/1").orElseThrow().getSourcePathPrefix());
    }

    @Test
    void invalidPatternIsSkippedNotFatal() {
        RouteRegistry registry = new RouteRegistry();
        registry.replaceAll(List.of(route("bad", "/a/{unclosed"), route("ok", "/b/**")));

        assertEquals(1, registry.size());
        assertTrue(registry.find("/a/x").isEmpty());
    }
}
