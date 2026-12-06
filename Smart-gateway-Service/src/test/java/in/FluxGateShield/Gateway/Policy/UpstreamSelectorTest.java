package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UpstreamSelectorTest {

    private final UpstreamHealthRegistry health = new UpstreamHealthRegistry();
    private final UpstreamSelector selector = new UpstreamSelector(health);

    private static GatewayRoute threeBackends() {
        RoutePolicies policies = new RoutePolicies();
        RoutePolicies.LoadBalancing loadBalancing = new RoutePolicies.LoadBalancing();
        loadBalancing.setStrategy("ROUND_ROBIN");
        loadBalancing.setUpstreams(List.of(upstream("http://b:9000"), upstream("http://c:9000")));
        policies.setLoadBalancing(loadBalancing);
        return PolicyTestRoutes.route(policies);
    }

    private static RoutePolicies.Upstream upstream(String url) {
        RoutePolicies.Upstream upstream = new RoutePolicies.Upstream();
        upstream.setUrl(url);
        return upstream;
    }

    @Test
    void roundRobinRotatesTheFirstChoice() {
        GatewayRoute route = threeBackends();
        MockHttpServletRequest request = new MockHttpServletRequest();
        assertEquals("http://a:9000", selector.candidates(route, request).get(0));
        assertEquals("http://b:9000", selector.candidates(route, request).get(0));
        assertEquals("http://c:9000", selector.candidates(route, request).get(0));
        assertEquals("http://a:9000", selector.candidates(route, request).get(0));
    }

    @Test
    void unhealthyBackendIsSkipped() {
        health.recordFailure("http://b:9000", 1, "test");
        List<String> candidates = selector.candidates(threeBackends(), new MockHttpServletRequest());
        assertFalse(candidates.contains("http://b:9000"));
        assertEquals(2, candidates.size());
    }

    @Test
    void blueGreenSendsEverythingToTheActiveColour() {
        RoutePolicies policies = new RoutePolicies();
        RoutePolicies.BlueGreen blueGreen = new RoutePolicies.BlueGreen();
        blueGreen.setBlueUrl("http://blue:9000");
        blueGreen.setGreenUrl("http://green:9000");
        blueGreen.setActive("GREEN");
        policies.setBlueGreen(blueGreen);
        assertEquals(List.of("http://green:9000"),
                selector.candidates(PolicyTestRoutes.route(policies), new MockHttpServletRequest()));
    }

    @Test
    void canaryHeaderForcesTheCanaryFirst() {
        RoutePolicies policies = new RoutePolicies();
        RoutePolicies.Canary canary = new RoutePolicies.Canary();
        canary.setUrl("http://canary:9000");
        canary.setWeightPercent(0);
        canary.setHeaderName("X-Canary");
        canary.setHeaderValue("true");
        policies.setCanary(canary);
        GatewayRoute route = PolicyTestRoutes.route(policies);

        MockHttpServletRequest tester = new MockHttpServletRequest();
        tester.addHeader("X-Canary", "true");
        assertEquals(List.of("http://canary:9000", "http://a:9000"), selector.candidates(route, tester));
        assertEquals(List.of("http://a:9000"), selector.candidates(route, new MockHttpServletRequest()));   // weight 0
    }
}
