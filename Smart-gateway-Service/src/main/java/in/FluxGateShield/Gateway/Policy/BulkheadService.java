package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * NEW - policies.bulkhead: max number of requests of ONE route running at the same time.
 * <p>
 * Why? Without it, one slow backend keeps all Tomcat threads busy and then EVERY route of EVERY tenant
 * stops working. With a bulkhead (like the walls in a ship), the slow route can only use its own
 * share; extra requests get a fast 503 instead of waiting.
 * Per gateway instance (semaphore in memory).
 */
@Component
public class BulkheadService {

    /** Returned by acquire(); close() gives the slot back. Use with try-with-resources. */
    public interface Permit extends AutoCloseable {
        @Override
        void close();

        Permit NONE = () -> { };
    }

    private final Map<String, Semaphore> semaphores = new ConcurrentHashMap<>();

    public Permit acquire(GatewayRoute route) {
        RoutePolicies.Bulkhead bulkhead = route.policiesOrEmpty().getBulkhead();
        if (bulkhead == null || bulkhead.getMaxConcurrentRequests() == null || bulkhead.getMaxConcurrentRequests() <= 0) {
            return Permit.NONE;
        }
        int max = bulkhead.getMaxConcurrentRequests();
        // the limit is part of the key: changing it in the console creates a fresh semaphore
        String key = route.getOrganizationId() + ":" + route.getRouteId() + ":" + max;
        Semaphore semaphore = semaphores.computeIfAbsent(key, k -> new Semaphore(max));
        if (!semaphore.tryAcquire()) {
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.RETRY_AFTER, "1");
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, GatewayOutcome.BULKHEAD_FULL,
                    "Too many requests are running on this API right now, try again in a moment", headers);
        }
        return semaphore::release;
    }
}
