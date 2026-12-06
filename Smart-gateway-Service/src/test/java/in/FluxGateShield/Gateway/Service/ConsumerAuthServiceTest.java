package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayConsumer;
import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.AuthenticatedConsumer;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** API key part of ConsumerAuthService - no Redis, no network needed. */
class ConsumerAuthServiceTest {

    private final ConsumerRegistry registry = new ConsumerRegistry();
    private final ConsumerAuthService auth = new ConsumerAuthService(registry, 1000);

    @BeforeEach
    void setUp() {
        registry.replaceAll(List.of(
                consumer(7L, 1L, "android-app", key("fgs_valid", null), key("fgs_expired", 1000L)),
                consumer(9L, 2L, "other-tenant-app", key("fgs_other_org", null))));
    }

    @Test
    void openRouteNeedsNoCredentials() {
        assertNull(auth.authenticate(route("NONE"), new MockHttpServletRequest()));
        assertNull(auth.authenticate(route(null), new MockHttpServletRequest()));
    }

    @Test
    void validKeyReturnsTheConsumer() {
        AuthenticatedConsumer consumer = auth.authenticate(route("API_KEY"), withKey("fgs_valid"));
        assertEquals(7L, consumer.consumerId());
        assertEquals("API_KEY", consumer.authMethod());
        assertEquals("FREE", consumer.planName());
    }

    @Test
    void missingKeyIs401WithChallenge() {
        GatewayPolicyException e = assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("API_KEY"), new MockHttpServletRequest()));
        assertEquals(HttpStatus.UNAUTHORIZED, e.getStatus());
        assertEquals(GatewayOutcome.UNAUTHORIZED, e.getOutcome());
        assertNotNull(e.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void wrongOrExpiredKeyIs401() {
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("API_KEY"), withKey("fgs_wrong"))).getStatus());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("API_KEY"), withKey("fgs_expired"))).getStatus());
    }

    @Test
    void keyOfAnotherOrganizationIs403() {
        GatewayPolicyException e = assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("API_KEY"), withKey("fgs_other_org")));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
        assertEquals(GatewayOutcome.FORBIDDEN, e.getOutcome());
    }

    @Test
    void keyOrJwtRouteAcceptsKeyAndRejectsMissingCredentials() {
        assertEquals(7L, auth.authenticate(route("API_KEY_OR_JWT"), withKey("fgs_valid")).consumerId());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("API_KEY_OR_JWT"), new MockHttpServletRequest())).getStatus());
    }

    @Test
    void jwtRouteWithoutBearerIs401() {
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("JWT"), withKey("fgs_valid"))).getStatus());
    }

    @Test
    void unknownModeFailsClosed() {
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, assertThrows(GatewayPolicyException.class,
                () -> auth.authenticate(route("SOMETHING"), withKey("fgs_valid"))).getStatus());
    }

    // ------------------------------------------------------------------ helpers

    private static GatewayRoute route(String authMode) {
        GatewayRoute route = new GatewayRoute();
        route.setRouteId("orders-v1");
        route.setOrganizationId(1L);
        route.setAuthMode(authMode);
        return route;
    }

    private static MockHttpServletRequest withKey(String key) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(ConsumerAuthService.API_KEY_HEADER, key);
        return request;
    }

    private static GatewayConsumer.ApiKey key(String raw, Long expiresAtEpochMs) {
        GatewayConsumer.ApiKey key = new GatewayConsumer.ApiKey();
        key.setKeyHash(ConsumerAuthService.sha256(raw));
        key.setExpiresAtEpochMs(expiresAtEpochMs);
        return key;
    }

    private static GatewayConsumer consumer(Long id, Long orgId, String name, GatewayConsumer.ApiKey... keys) {
        GatewayConsumer consumer = new GatewayConsumer();
        consumer.setConsumerId(id);
        consumer.setOrganizationId(orgId);
        consumer.setName(name);
        consumer.setPlanName("FREE");
        consumer.setRequestsPerMinute(60);
        consumer.setApiKeys(List.of(keys));
        return consumer;
    }
}
