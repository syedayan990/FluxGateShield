package in.FluxGateShield.Analytics.Event;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Message the Smart Gateway publishes on Kafka for EVERY request.
 * <p>
 * IMPORTANT: must have the same field names as
 * Smart-gateway-Service / DTOs / TrafficEvent.java
 */
@Getter
@Setter
@NoArgsConstructor
public class TrafficEvent {

    private String eventId;
    private String correlationId;
    private Long organizationId;
    private String routeId;
    private String method;
    private String path;
    private int statusCode;
    private String outcome;
    private long latencyMs;
    private boolean rateLimited;
    private boolean idempotentReplay;
    private String clientIp;
    private Instant timestamp;
    private Long consumerId;       // NEW: who called (null on open routes)
    private String consumerName;   // NEW
    private String traceId;        // NEW: W3C trace id
}
