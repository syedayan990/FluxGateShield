package in.FluxGateShield.Gateway.DTOs;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * One message per request, published to Kafka topic "gateway-traffic-events".
 * The Analytics Service consumes it and builds the dashboards from it.
 * <p>
 * IMPORTANT: the Analytics Service has a class with the SAME field names.
 * If you add / rename a field here, change it there as well.
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class TrafficEvent {

    private String eventId;            // unique id, analytics uses it to ignore duplicates
    private String correlationId;      // same value as the X-Correlation-Id header
    private Long organizationId;       // null when no route matched
    private String routeId;            // null when no route matched
    private String method;
    private String path;
    private int statusCode;
    private String outcome;            // GatewayOutcome name, e.g. RATE_LIMITED
    private long latencyMs;
    private boolean rateLimited;
    private boolean idempotentReplay;
    private String clientIp;
    private Instant timestamp;
    private Long consumerId;           // NEW: null on open routes
    private String consumerName;       // NEW
    private String traceId;            // NEW: W3C trace id, same as the X-Trace-Id response header
}
