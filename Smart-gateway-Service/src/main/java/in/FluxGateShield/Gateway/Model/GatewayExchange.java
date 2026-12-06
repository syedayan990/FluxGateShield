package in.FluxGateShield.Gateway.Model;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import lombok.Getter;
import lombok.Setter;

/**
 * Everything the gateway learns about ONE request while it is being processed.
 * <p>
 * It is filled step by step inside GatewayService (which route matched, was it
 * rate limited, what did the backend answer...) and at the end it is turned into
 * a TrafficEvent and sent to Kafka for the Analytics Service.
 */
@Getter
@Setter
public class GatewayExchange {

    private final String correlationId;
    private final String method;
    private final String path;
    private final String clientIp;
    private final long startedAtNanos = System.nanoTime();

    /** Null when no route matched. */
    private GatewayRoute route;

    private GatewayOutcome outcome = GatewayOutcome.GATEWAY_ERROR;
    private int statusCode;
    private boolean rateLimited;
    private boolean idempotentReplay;
    /** NEW: who called (null on open routes or when authentication failed). */
    private AuthenticatedConsumer consumer;
    /** NEW: W3C trace id (traceparent), also returned as X-Trace-Id */
    private String traceId;

    public GatewayExchange(String correlationId, String method, String path, String clientIp) {
        this.correlationId = correlationId;
        this.method = method;
        this.path = path;
        this.clientIp = clientIp;
    }

    /** How long the gateway took for this request, in milliseconds. */
    public long elapsedMillis() {
        return (System.nanoTime() - startedAtNanos) / 1_000_000;
    }
}
