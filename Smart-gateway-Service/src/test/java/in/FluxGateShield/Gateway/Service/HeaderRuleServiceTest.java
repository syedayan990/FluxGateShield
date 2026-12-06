package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.HeaderRule;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HeaderRuleServiceTest {

    private static HeaderRule rule(String direction, String action, String name, String value) {
        HeaderRule rule = new HeaderRule();
        rule.setDirection(direction);
        rule.setAction(action);
        rule.setHeaderName(name);
        rule.setHeaderValue(value);
        return rule;
    }

    @Test
    void appliesOnlyRulesOfTheGivenDirection() {
        GatewayRoute route = new GatewayRoute();
        route.setHeaderRules(List.of(
                rule("REQUEST", "ADD", "X-Source", "gateway"),
                rule("RESPONSE", "REMOVE", "Server", null),
                rule("REQUEST", "ADD", "Host", "evil.com")));   // protected -> ignored

        HttpHeaders request = new HttpHeaders();
        request.set("Host", "api.acme.com");
        new HeaderRuleService().apply(route, HeaderRuleService.REQUEST, request);

        assertEquals("gateway", request.getFirst("X-Source"));
        assertEquals("api.acme.com", request.getFirst("Host"));

        HttpHeaders response = new HttpHeaders();
        response.set("Server", "nginx");
        new HeaderRuleService().apply(route, HeaderRuleService.RESPONSE, response);

        assertNull(response.getFirst("Server"));
    }
}
