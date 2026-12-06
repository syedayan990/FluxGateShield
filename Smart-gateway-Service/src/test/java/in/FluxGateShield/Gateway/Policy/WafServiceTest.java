package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class WafServiceTest {

    private final WafService waf = new WafService(65536);

    private static GatewayRoute wafRoute() {
        RoutePolicies policies = new RoutePolicies();
        RoutePolicies.Waf settings = new RoutePolicies.Waf();
        settings.setEnabled(true);
        policies.setWaf(settings);
        return PolicyTestRoutes.route(policies);
    }

    private static MockHttpServletRequest get(String uri, String query) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setQueryString(query);
        return request;
    }

    @Test
    void blocksTypicalAttacks() {
        assertBlocked(get("/acme/users", "id=1%27%20or%20%271%27=%271"));
        assertBlocked(get("/acme/q", "x=1%20UNION%20SELECT%20password%20FROM%20users"));
        assertBlocked(get("/acme/a", "q=%3Cscript%3Ealert(1)%3C/script%3E"));
        assertBlocked(get("/acme/f", "p=%252e%252e%252fetc%252fpasswd"));   // double encoded ../
    }

    @Test
    void letsNormalTrafficThrough() {
        assertDoesNotThrow(() -> waf.inspect(wafRoute(), get("/acme/orders/42", "page=2&sort=desc"), new byte[0]));
        assertDoesNotThrow(() -> waf.inspect(wafRoute(), get("/acme/search", "q=select%20a%20product%20from%20the%20list"), new byte[0]));
        assertDoesNotThrow(() -> waf.inspect(wafRoute(), get("/acme/users", "name=O'Brien"), new byte[0]));
    }

    @Test
    void checksJsonBodies() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/acme/comments");
        request.setContentType("application/json");
        byte[] body = "{\"text\":\"<script>steal(document.cookie)</script>\"}".getBytes(StandardCharsets.UTF_8);
        assertBlocked(request, body);
    }

    @Test
    void disabledWafDoesNothing() {
        GatewayRoute open = PolicyTestRoutes.route(null);
        assertDoesNotThrow(() -> waf.inspect(open, get("/acme/x", "q=%3Cscript%3E"), new byte[0]));
    }

    private void assertBlocked(MockHttpServletRequest request) {
        assertBlocked(request, new byte[0]);
    }

    private void assertBlocked(MockHttpServletRequest request, byte[] body) {
        GatewayPolicyException exception = assertThrows(GatewayPolicyException.class,
                () -> waf.inspect(wafRoute(), request, body));
        assertEquals(GatewayOutcome.WAF_BLOCKED, exception.getOutcome());
    }
}
