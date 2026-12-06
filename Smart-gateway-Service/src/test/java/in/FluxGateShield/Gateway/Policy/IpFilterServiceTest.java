package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IpFilterServiceTest {

    private final IpFilterService service = new IpFilterService();

    private static GatewayRoute route(List<String> allow, List<String> deny) {
        RoutePolicies policies = new RoutePolicies();
        RoutePolicies.IpFilter filter = new RoutePolicies.IpFilter();
        filter.setAllow(allow);
        filter.setDeny(deny);
        policies.setIpFilter(filter);
        return PolicyTestRoutes.route(policies);
    }

    @Test
    void allowListOnlyLetsThoseNetworksIn() {
        GatewayRoute route = route(List.of("10.0.0.0/8", "2001:db8::/32"), List.of());
        assertDoesNotThrow(() -> service.check(route, "10.20.30.40"));
        assertDoesNotThrow(() -> service.check(route, "2001:db8:1::5"));
        assertThrows(GatewayPolicyException.class, () -> service.check(route, "8.8.8.8"));
    }

    @Test
    void denyWinsOverAllow() {
        GatewayRoute route = route(List.of("10.0.0.0/8"), List.of("10.0.0.7"));
        assertThrows(GatewayPolicyException.class, () -> service.check(route, "10.0.0.7"));
        assertDoesNotThrow(() -> service.check(route, "10.0.0.8"));
    }

    @Test
    void routeWithoutFilterAllowsEveryone() {
        assertDoesNotThrow(() -> service.check(PolicyTestRoutes.route(null), "1.2.3.4"));
    }

    @Test
    void cidrMath() {
        assertTrue(IpFilterService.Cidr.parse("192.168.1.0/25").contains(IpFilterService.parseLiteral("192.168.1.127")));
        assertFalse(IpFilterService.Cidr.parse("192.168.1.0/25").contains(IpFilterService.parseLiteral("192.168.1.128")));
        assertNull(IpFilterService.parseLiteral("example.com"));   // never a DNS lookup
    }
}
