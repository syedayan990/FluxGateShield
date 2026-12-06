package in.FluxGateShield.Analytics.Document;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * MongoDB collection "route_metrics_minute": pre-calculated counters,
 * ONE document per (organization, route, minute).
 * <p>
 * Why? Dashboards ask things like "requests per minute for the last 24h".
 * Counting millions of raw logs every time is slow. Instead, every incoming event
 * just does "+1" on the right minute-document ($inc in MongoDB). A 24h chart then
 * reads at most 1440 small documents per route. This is called pre-aggregation.
 * <p>
 * _id = "orgId:routeId:epochMinute", e.g. "3:orders-v1:29541120"
 */
@Getter
@Setter
@NoArgsConstructor
@Document(collection = RouteMetricMinute.COLLECTION)
public class RouteMetricMinute {

    public static final String COLLECTION = "route_metrics_minute";

    /**
     * Latency histogram buckets (upper bounds in ms). A request of 70 ms goes into "le_100".
     * Used to estimate p95 latency without storing every single value.
     */
    public static final long[] LATENCY_BUCKETS_MS = {10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000};
    public static final String OVERFLOW_BUCKET = "le_inf";

    @Id
    private String id;
    private Long organizationId;
    private String routeId;
    private Instant minute;

    private long totalRequests;
    private long successCount;        // status < 400
    private long clientErrorCount;    // status 4xx (includes 429)
    private long serverErrorCount;    // status 5xx (backend errors, timeouts, gateway errors)
    private long rateLimitedCount;
    private long idempotentReplayCount;
    private long totalLatencyMs;
    private long maxLatencyMs;
    private Map<String, Long> latencyBuckets = new HashMap<>();

    public static String bucketFor(long latencyMs) {
        for (long bound : LATENCY_BUCKETS_MS) {
            if (latencyMs <= bound) {
                return "le_" + bound;
            }
        }
        return OVERFLOW_BUCKET;
    }
}
