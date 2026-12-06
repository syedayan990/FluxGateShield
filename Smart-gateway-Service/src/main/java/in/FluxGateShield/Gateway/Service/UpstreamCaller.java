package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.CompiledRoute;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.ProxyResponse;
import in.FluxGateShield.Gateway.Model.StreamingProxyResponse;
import in.FluxGateShield.Gateway.Policy.CircuitBreakerRegistry;
import in.FluxGateShield.Gateway.Policy.UpstreamSelector;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * NEW - sends a request to the backend(s) of a route, with load balancing, circuit breaker and retry.
 * <pre>
 *   candidates = UpstreamSelector (blue-green / canary / load balancing / health)
 *   for each attempt (max = policies.retry.maxAttempts, 1 when no retry policy):
 *       next candidate whose circuit is not OPEN   (none left -> 503 CIRCUIT_OPEN)
 *       send it
 *         connection error / timeout -> circuit failure, try the next candidate
 *         5xx listed in retryOnStatus -> circuit failure, try the next candidate
 *         anything else               -> circuit success (5xx = failure), return it
 * </pre>
 * Retries only for idempotent HTTP methods (GET, HEAD, OPTIONS, PUT, DELETE): repeating a POST could
 * create an order twice. The last answer / error is returned when all attempts are used up.
 */
@Slf4j
@Service
public class UpstreamCaller {

    private static final Set<String> RETRYABLE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "PUT", "DELETE");

    private final ProxyService proxyService;
    private final UpstreamSelector upstreamSelector;
    private final CircuitBreakerRegistry circuitBreakers;

    public UpstreamCaller(ProxyService proxyService, UpstreamSelector upstreamSelector,
                          CircuitBreakerRegistry circuitBreakers) {
        this.proxyService = proxyService;
        this.upstreamSelector = upstreamSelector;
        this.circuitBreakers = circuitBreakers;
    }

    public ProxyResponse call(CompiledRoute route, HttpServletRequest request, HttpHeaders outgoing, byte[] body) {
        return execute(route, request,
                baseUrl -> proxyService.forward(route, request, outgoing, body, baseUrl),
                ProxyResponse::getStatusCode,
                response -> { });
    }

    public StreamingProxyResponse callStreaming(CompiledRoute route, HttpServletRequest request,
                                                HttpHeaders outgoing, byte[] body) {
        return execute(route, request,
                baseUrl -> proxyService.forwardStreaming(route, request, outgoing, body, baseUrl),
                StreamingProxyResponse::statusCode,
                UpstreamCaller::closeQuietly);
    }

    private <R> R execute(CompiledRoute compiledRoute, HttpServletRequest request,
                          Function<String, R> send, ToIntFunction<R> statusOf, Consumer<R> discard) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        RoutePolicies policies = route.policiesOrEmpty();
        RoutePolicies.CircuitBreaker breakerPolicy = policies.getCircuitBreaker();
        RoutePolicies.Retry retry = policies.getRetry();

        boolean retryable = retry != null && RETRYABLE_METHODS.contains(request.getMethod().toUpperCase());
        int maxAttempts = retryable && retry.getMaxAttempts() != null ? Math.max(1, retry.getMaxAttempts()) : 1;
        long backoffMs = retry != null && retry.getBackoffMs() != null ? retry.getBackoffMs() : 0;
        Set<Integer> retryOnStatus = retry != null && retry.getRetryOnStatus() != null
                ? new HashSet<>(retry.getRetryOnStatus()) : Set.of();

        List<String> candidates = upstreamSelector.candidates(route, request);
        GatewayPolicyException lastError = null;
        R lastRetryableResponse = null;
        int attempts = 0;

        for (int i = 0; attempts < maxAttempts && i < candidates.size() * maxAttempts; i++) {
            String baseUrl = candidates.get(i % candidates.size());
            String breakerKey = route.getOrganizationId() + ":" + route.getRouteId() + "|" + baseUrl;
            if (!circuitBreakers.allow(breakerKey, breakerPolicy)) {
                continue;                                   // circuit OPEN: skip this backend
            }
            attempts++;
            if (attempts > 1) {
                pause(backoffMs);
                log.info("Route {}: retry {} of {} -> {}", route.getRouteId(), attempts, maxAttempts, baseUrl);
            }
            try {
                R response = send.apply(baseUrl);
                int status = statusOf.applyAsInt(response);
                if (status >= 500) {
                    circuitBreakers.onFailure(breakerKey, breakerPolicy);
                } else {
                    circuitBreakers.onSuccess(breakerKey, breakerPolicy);
                }
                if (retryOnStatus.contains(status) && attempts < maxAttempts) {
                    if (lastRetryableResponse != null) {
                        discard.accept(lastRetryableResponse);
                    }
                    lastRetryableResponse = response;       // keep it: if nothing better comes, the client gets it
                    continue;
                }
                if (lastRetryableResponse != null) {
                    discard.accept(lastRetryableResponse);
                }
                return response;
            } catch (GatewayPolicyException exception) {
                if (exception.getOutcome() != GatewayOutcome.TARGET_UNAVAILABLE
                        && exception.getOutcome() != GatewayOutcome.TARGET_TIMEOUT) {
                    throw exception;
                }
                circuitBreakers.onFailure(breakerKey, breakerPolicy);
                lastError = exception;
            }
        }

        if (lastRetryableResponse != null) {
            return lastRetryableResponse;
        }
        if (lastError != null) {
            throw lastError;
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "5");
        throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, GatewayOutcome.CIRCUIT_OPEN,
                "The backend of this API is temporarily disabled after repeated failures (circuit breaker open)", headers);
    }

    private static void pause(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(StreamingProxyResponse response) {
        try {
            response.body().close();
        } catch (IOException ignored) {
            // nothing useful to do
        }
    }
}
