package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NEW - policies.circuitBreaker: stop sending traffic to a backend that keeps failing.
 * <pre>
 *            N failures in a row                 openSeconds passed
 *   CLOSED ───────────────────────► OPEN ───────────────────────────► HALF_OPEN
 *     ▲      (all requests pass)      (no request is sent,              (ONE test request)
 *     │                                 fast 503 or next backend)           │
 *     └──────────── test request OK ───────────────────────────────────────┘
 *                   test request failed -> back to OPEN
 * </pre>
 * Failure = connection error, timeout or HTTP 5xx. One breaker per (route, backend URL).
 * State is kept in memory of each gateway instance (that is how Resilience4j / Envoy do it too:
 * every instance judges the backend from its own point of view).
 * Written by hand (~100 lines) instead of a library, so the mechanism is easy to read and explain.
 */
@Slf4j
@Component
public class CircuitBreakerRegistry {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final Map<String, Breaker> breakers = new ConcurrentHashMap<>();

    /** @return false = circuit open, do not call this backend now */
    public boolean allow(String key, RoutePolicies.CircuitBreaker policy) {
        if (!enabled(policy)) {
            return true;
        }
        return breakers.computeIfAbsent(key, k -> new Breaker()).allow(key);
    }

    public void onSuccess(String key, RoutePolicies.CircuitBreaker policy) {
        if (enabled(policy)) {
            breakers.computeIfAbsent(key, k -> new Breaker()).success(key);
        }
    }

    public void onFailure(String key, RoutePolicies.CircuitBreaker policy) {
        if (enabled(policy)) {
            breakers.computeIfAbsent(key, k -> new Breaker()).failure(key,
                    policy.getFailureThreshold() == null ? 5 : policy.getFailureThreshold(),
                    policy.getOpenSeconds() == null ? 30 : policy.getOpenSeconds());
        }
    }

    /** For GET /health/upstreams. */
    public Map<String, String> snapshot() {
        Map<String, String> result = new LinkedHashMap<>();
        breakers.forEach((key, breaker) -> result.put(key, breaker.describe()));
        return result;
    }

    private static boolean enabled(RoutePolicies.CircuitBreaker policy) {
        return policy != null && policy.isEnabled();
    }

    /** One circuit. synchronized: several request threads update it at the same time. */
    private static final class Breaker {
        private State state = State.CLOSED;
        private int consecutiveFailures;
        private long openUntilMillis;
        private boolean trialInFlight;

        synchronized boolean allow(String key) {
            if (state == State.OPEN) {
                if (System.currentTimeMillis() < openUntilMillis) {
                    return false;
                }
                state = State.HALF_OPEN;          // waiting time is over: let ONE request test the backend
                trialInFlight = false;
                log.info("Circuit {} HALF_OPEN - sending one test request", key);
            }
            if (state == State.HALF_OPEN) {
                if (trialInFlight) {
                    return false;                  // a test request is already running
                }
                trialInFlight = true;
            }
            return true;
        }

        synchronized void success(String key) {
            if (state != State.CLOSED) {
                log.info("Circuit {} CLOSED - backend is healthy again", key);
            }
            state = State.CLOSED;
            consecutiveFailures = 0;
            trialInFlight = false;
        }

        synchronized void failure(String key, int threshold, int openSeconds) {
            consecutiveFailures++;
            if (state == State.HALF_OPEN || consecutiveFailures >= threshold) {
                if (state != State.OPEN) {
                    log.warn("Circuit {} OPEN for {} s after {} failure(s)", key, openSeconds, consecutiveFailures);
                }
                state = State.OPEN;
                openUntilMillis = System.currentTimeMillis() + openSeconds * 1000L;
                trialInFlight = false;
            }
        }

        synchronized String describe() {
            return state + (state == State.OPEN
                    ? " (" + Math.max(0, (openUntilMillis - System.currentTimeMillis()) / 1000) + " s left)"
                    : " (failures in a row: " + consecutiveFailures + ")");
        }
    }
}
