package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Model.CompiledRoute;
import in.FluxGateShield.Gateway.Service.RouteRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * NEW - policies.healthCheck: ACTIVE health checks of backends.
 * <p>
 * Every few seconds (gateway.health-check.tick-ms) it looks at all routes with a healthCheck policy and sends
 * "GET &lt;backend&gt;&lt;path&gt;" to every backend that is due. 2xx/3xx = healthy. unhealthyThreshold failures in a
 * row = DOWN -> UpstreamSelector stops choosing it. One success = UP again.
 * Calls are asynchronous (sendAsync), so one slow backend never delays the others.
 * (The circuit breaker is the PASSIVE side: it reacts to real traffic failures.)
 */
@Slf4j
@Component
public class UpstreamHealthChecker {

    private final RouteRegistry routeRegistry;
    private final UpstreamSelector upstreamSelector;
    private final UpstreamHealthRegistry healthRegistry;
    private final HttpClient httpClient;
    private final Duration timeout;

    public UpstreamHealthChecker(RouteRegistry routeRegistry,
                                 UpstreamSelector upstreamSelector,
                                 UpstreamHealthRegistry healthRegistry,
                                 HttpClient upstreamHttpClient,
                                 @Value("${gateway.health-check.timeout-ms:2000}") long timeoutMs) {
        this.routeRegistry = routeRegistry;
        this.upstreamSelector = upstreamSelector;
        this.healthRegistry = healthRegistry;
        this.httpClient = upstreamHttpClient;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    @Scheduled(fixedDelayString = "${gateway.health-check.tick-ms:5000}", initialDelayString = "${gateway.health-check.tick-ms:5000}")
    public void checkAll() {
        for (CompiledRoute compiledRoute : routeRegistry.all()) {
            RoutePolicies.HealthCheck healthCheck = compiledRoute.getGatewayRoute().policiesOrEmpty().getHealthCheck();
            if (healthCheck == null) {
                continue;
            }
            int interval = healthCheck.getIntervalSeconds() == null ? 10 : healthCheck.getIntervalSeconds();
            int threshold = healthCheck.getUnhealthyThreshold() == null ? 2 : healthCheck.getUnhealthyThreshold();
            String path = healthCheck.getPath() == null ? "/health" : healthCheck.getPath();
            for (String baseUrl : upstreamSelector.allBackends(compiledRoute.getGatewayRoute())) {
                if (healthRegistry.dueForCheck(baseUrl, interval)) {
                    check(baseUrl, path, threshold);
                }
            }
        }
    }

    private void check(String baseUrl, String path, int threshold) {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(UpstreamHealthRegistry.key(baseUrl) + path))
                    .timeout(timeout).GET().build();
        } catch (IllegalArgumentException exception) {
            healthRegistry.recordFailure(baseUrl, threshold, "invalid URL");
            return;
        }
        httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .whenComplete((response, error) -> {
                    if (error == null && response.statusCode() < 400) {
                        if (!healthRegistry.isHealthy(baseUrl)) {
                            log.info("Health check: backend {} is UP again", baseUrl);
                        }
                        healthRegistry.recordSuccess(baseUrl);
                    } else {
                        String reason = error != null ? error.getClass().getSimpleName() : "HTTP " + response.statusCode();
                        if (healthRegistry.recordFailure(baseUrl, threshold, reason)) {
                            log.warn("Health check: backend {} is DOWN ({})", baseUrl, reason);
                        }
                    }
                });
    }
}
