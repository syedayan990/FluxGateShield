package in.FluxGateShield.Analytics.Document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/**
 * MongoDB collection "request_logs": one document per request that went through the gateway.
 * <p>
 * Used for the "Recent requests" table and to trace a single request by correlationId.
 * Old documents are deleted automatically by a TTL index (see MongoIndexInitializer).
 * <p>
 * _id = eventId from the gateway. If Kafka delivers the same event twice,
 * the second insert fails with a duplicate key and we simply skip it
 * -> every request is counted exactly once.
 */
@Getter
@Setter
@NoArgsConstructor
@Document(collection = RequestLog.COLLECTION)
public class RequestLog {

    public static final String COLLECTION = "request_logs";

    @Id
    private String id;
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
    private Long consumerId;       // NEW
    private String consumerName;   // NEW
    private String traceId;        // NEW
    /**
     * AUD-10: false = log stored but the per-minute counters not applied yet (e.g. the upsert failed and the event is
     * retried); true = applied. null (documents written before this field existed) is treated as applied.
     */
    private Boolean metricsApplied;
}
