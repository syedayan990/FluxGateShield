package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CircuitBreakerRegistryTest {

    private final CircuitBreakerRegistry registry = new CircuitBreakerRegistry();

    private static RoutePolicies.CircuitBreaker policy() {
        RoutePolicies.CircuitBreaker policy = new RoutePolicies.CircuitBreaker();
        policy.setEnabled(true);
        policy.setFailureThreshold(2);
        policy.setOpenSeconds(1);
        return policy;
    }

    @Test
    void opensAfterFailuresThenTestsAgainAndCloses() throws InterruptedException {
        RoutePolicies.CircuitBreaker policy = policy();
        String key = "1:orders|http://a:9000";

        assertTrue(registry.allow(key, policy));
        registry.onFailure(key, policy);
        assertTrue(registry.allow(key, policy));        // 1 failure < threshold 2
        registry.onFailure(key, policy);
        assertFalse(registry.allow(key, policy));       // OPEN

        Thread.sleep(1100);
        assertTrue(registry.allow(key, policy));        // HALF_OPEN: one test request
        assertFalse(registry.allow(key, policy));       // ... and only one
        registry.onSuccess(key, policy);
        assertTrue(registry.allow(key, policy));        // CLOSED again
    }

    @Test
    void failedTestRequestOpensAgain() throws InterruptedException {
        RoutePolicies.CircuitBreaker policy = policy();
        String key = "1:orders|http://b:9000";
        registry.onFailure(key, policy);
        registry.onFailure(key, policy);
        Thread.sleep(1100);
        assertTrue(registry.allow(key, policy));
        registry.onFailure(key, policy);
        assertFalse(registry.allow(key, policy));
    }

    @Test
    void noPolicyMeansAlwaysAllowed() {
        assertTrue(registry.allow("x", null));
    }
}
