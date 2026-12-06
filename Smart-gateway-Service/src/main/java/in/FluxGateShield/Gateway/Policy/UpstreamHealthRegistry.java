package in.FluxGateShield.Gateway.Policy;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NEW - result of the active health checks: is backend URL X up or down?
 * Unknown backends (never checked) count as healthy.
 */
@Component
public class UpstreamHealthRegistry {

    private static final class State {
        volatile boolean up = true;
        int consecutiveFailures;
        volatile long nextCheckAtMillis;
        volatile Instant lastCheck;
        volatile String lastError;
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();

    public boolean isHealthy(String baseUrl) {
        State state = states.get(key(baseUrl));
        return state == null || state.up;
    }

    /** true = this URL should be checked now (and reserves the next slot, so it is checked once per interval). */
    public boolean dueForCheck(String baseUrl, int intervalSeconds) {
        State state = states.computeIfAbsent(key(baseUrl), k -> new State());
        synchronized (state) {
            long now = System.currentTimeMillis();
            if (now < state.nextCheckAtMillis) {
                return false;
            }
            state.nextCheckAtMillis = now + intervalSeconds * 1000L;
            return true;
        }
    }

    public void recordSuccess(String baseUrl) {
        State state = states.computeIfAbsent(key(baseUrl), k -> new State());
        synchronized (state) {
            state.consecutiveFailures = 0;
            state.up = true;
            state.lastCheck = Instant.now();
            state.lastError = null;
        }
    }

    /** @return true if this failure took the backend DOWN (for logging) */
    public boolean recordFailure(String baseUrl, int unhealthyThreshold, String error) {
        State state = states.computeIfAbsent(key(baseUrl), k -> new State());
        synchronized (state) {
            state.consecutiveFailures++;
            state.lastCheck = Instant.now();
            state.lastError = error;
            boolean wasUp = state.up;
            if (state.consecutiveFailures >= unhealthyThreshold) {
                state.up = false;
            }
            return wasUp && !state.up;
        }
    }

    /** For GET /health/upstreams. */
    public Map<String, String> snapshot() {
        Map<String, String> result = new LinkedHashMap<>();
        states.forEach((url, state) -> {
            if (state.lastCheck != null) {
                result.put(url, (state.up ? "UP" : "DOWN") + " (checked " + state.lastCheck
                        + (state.lastError == null ? "" : ", last error: " + state.lastError) + ")");
            }
        });
        return result;
    }

    static String key(String baseUrl) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
}
