package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.Model.GatewayExchange;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * NEW - Prometheus metrics of every request (scraped from GET /actuator/prometheus).
 * <pre>
 *   gateway_requests_seconds_count{route, organization, outcome, status}   number of requests
 *   gateway_requests_seconds_sum{...}                                      total time
 *   gateway_requests_seconds_bucket{..., le="0.1"}                         histogram -> p95 / p99 in Grafana
 * </pre>
 * Alert rules on these metrics: monitoring/alert-rules.yml.
 */
@Component
public class GatewayMetrics {

    private final MeterRegistry registry;

    public GatewayMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void record(GatewayExchange exchange) {
        String route = exchange.getRoute() == null ? "none" : exchange.getRoute().getRouteId();
        String organization = exchange.getRoute() == null ? "none" : String.valueOf(exchange.getRoute().getOrganizationId());
        Timer.builder("gateway.requests")
                .description("Requests handled by the Smart Gateway")
                .tag("route", route)
                .tag("organization", organization)
                .tag("outcome", exchange.getOutcome().name())
                .tag("status", (exchange.getStatusCode() / 100) + "xx")
                .publishPercentileHistogram()
                .register(registry)
                .record(exchange.elapsedMillis(), TimeUnit.MILLISECONDS);
    }
}
