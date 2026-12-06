package in.FluxGateShield.Gateway.Controller;

import in.FluxGateShield.Gateway.DTOs.ResponseDto.HealthResponse;
import in.FluxGateShield.Gateway.Policy.CircuitBreakerRegistry;
import in.FluxGateShield.Gateway.Policy.UpstreamHealthRegistry;
import in.FluxGateShield.Gateway.Service.GatewayConfigurationLoader;
import in.FluxGateShield.Gateway.Service.RouteRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * GET /health - is the gateway up, and has it loaded its routes?
 * (More specific than the catch-all "/**" in GatewayController, so Spring calls this one.)
 */
@RestController
@RequestMapping("/health")
public class HealthController {

    private final String serviceName;
    private final String serviceDescription;
    private final RouteRegistry routeRegistry;
    private final GatewayConfigurationLoader configurationLoader;
    private final UpstreamHealthRegistry upstreamHealthRegistry;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    public HealthController(@Value("${info.app.name}") String serviceName,
                            @Value("${info.app.description}") String serviceDescription,
                            RouteRegistry routeRegistry,
                            GatewayConfigurationLoader configurationLoader,
                            UpstreamHealthRegistry upstreamHealthRegistry,
                            CircuitBreakerRegistry circuitBreakerRegistry) {
        this.serviceName = serviceName;
        this.serviceDescription = serviceDescription;
        this.routeRegistry = routeRegistry;
        this.configurationLoader = configurationLoader;
        this.upstreamHealthRegistry = upstreamHealthRegistry;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
    }

    @GetMapping
    public ResponseEntity<HealthResponse> health() {
        // AUD-4: DOWN (503) until the FIRST configuration refresh succeeded - before that the gateway knows no routes and
        // would answer every request with 404. Afterwards it stays UP even if a later refresh fails (last good config is
        // kept by design). Deliberately not based on the route count: an organization without routes is valid.
        boolean configured = configurationLoader.getLastSuccessfulRefresh() != null;
        HealthResponse body = new HealthResponse(
                serviceName,
                serviceDescription,
                configured ? "UP" : "DOWN",
                routeRegistry.size(),
                configurationLoader.getLastSuccessfulRefresh());
        return configured ? ResponseEntity.ok(body) : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    /**
     * NEW - GET /health/upstreams: result of the active health checks and the state of every circuit breaker
     * of THIS gateway instance. Handy while testing load balancing / circuit breaker.
     */
    @GetMapping("/upstreams")
    public ResponseEntity<Map<String, Object>> upstreams() {
        return ResponseEntity.ok(Map.of(
                "healthChecks", upstreamHealthRegistry.snapshot(),
                "circuitBreakers", circuitBreakerRegistry.snapshot()));
    }
}
