package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** B8 (SSRF): the gateway refuses non-public targets before forwarding. IP literals only - no DNS needed. */
class TargetAddressGuardTest {

    private final TargetAddressGuard strict = new TargetAddressGuard("");
    private final TargetAddressGuard dev = new TargetAddressGuard("host.docker.internal:9000");

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:8081/actuator/prometheus", "http://10.1.2.3", "http://172.20.0.5:8081", "http://192.168.0.10",
            "http://169.254.169.254/latest/meta-data/", "http://0.0.0.0:6379", "http://100.100.100.100", "http://[::1]",
            "http://[fc00::5]", "http://[fe80::1]", "http://localhost:6379", "http://api-management:8081", "http://redis:6379",
            "http://host.docker.internal:8081", "http://metadata.google.internal"})
    void blocksNonPublicTargets(String url) {
        GatewayPolicyException exception = assertThrows(GatewayPolicyException.class, () -> strict.check(route(), URI.create(url)));
        assertEquals(HttpStatus.BAD_GATEWAY, exception.getStatus());
        assertEquals(GatewayOutcome.TARGET_UNAVAILABLE, exception.getOutcome());
        assertEquals("The route's target address is not allowed", exception.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://93.184.216.34/anything", "http://8.8.8.8:80", "https://[2606:4700:4700::1111]"})
    void allowsPublicTargets(String url) {
        assertDoesNotThrow(() -> strict.check(route(), URI.create(url)));
    }

    @Test
    void allowlistIsExactHostAndPort() {
        assertDoesNotThrow(() -> dev.check(route(), URI.create("http://host.docker.internal:9000/anything")));
        assertThrows(GatewayPolicyException.class, () -> dev.check(route(), URI.create("http://host.docker.internal:8081")));
    }

    private static GatewayRoute route() {
        GatewayRoute route = new GatewayRoute();
        route.setRouteId("r1");
        route.setOrganizationId(6L);
        return route;
    }
}
