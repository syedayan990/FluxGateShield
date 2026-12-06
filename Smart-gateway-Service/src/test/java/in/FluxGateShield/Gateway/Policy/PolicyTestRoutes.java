package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;

import java.util.Set;

/** Small helper for the policy tests. */
final class PolicyTestRoutes {

    private PolicyTestRoutes() {
    }

    static GatewayRoute route(RoutePolicies policies) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId("orders-v1");
        route.setTargetBaseUrl("http://a:9000");
        route.setAllowedMethods(Set.of("GET", "POST"));
        route.setPolicies(policies);
        return route;
    }
}
