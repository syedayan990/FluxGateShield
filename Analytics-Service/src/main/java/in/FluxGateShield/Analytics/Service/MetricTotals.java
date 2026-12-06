package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Document.RouteMetricMinute;
import lombok.Getter;

import java.util.HashMap;
import java.util.Map;

/**
 * Adds up many minute-documents into one total
 * (e.g. all minutes of the last 24h, or all minutes of one route).
 */
@Getter
public class MetricTotals {

    private long totalRequests;
    private long successCount;
    private long clientErrorCount;
    private long serverErrorCount;
    private long rateLimitedCount;
    private long idempotentReplayCount;
    private long totalLatencyMs;
    private long maxLatencyMs;
    private final Map<String, Long> latencyBuckets = new HashMap<>();

    public void add(RouteMetricMinute minute) {
        totalRequests += minute.getTotalRequests();
        successCount += minute.getSuccessCount();
        clientErrorCount += minute.getClientErrorCount();
        serverErrorCount += minute.getServerErrorCount();
        rateLimitedCount += minute.getRateLimitedCount();
        idempotentReplayCount += minute.getIdempotentReplayCount();
        totalLatencyMs += minute.getTotalLatencyMs();
        maxLatencyMs = Math.max(maxLatencyMs, minute.getMaxLatencyMs());
        if (minute.getLatencyBuckets() != null) {
            minute.getLatencyBuckets().forEach((bucket, count) ->
                    latencyBuckets.merge(bucket, count == null ? 0 : count, Long::sum));
        }
    }

    public long avgLatencyMs() {
        return totalRequests == 0 ? 0 : Math.round((double) totalLatencyMs / totalRequests);
    }

    /** Server error rate in percent, rounded to 2 decimals. */
    public double errorRatePercent() {
        return totalRequests == 0 ? 0 : Math.round(serverErrorCount * 10000.0 / totalRequests) / 100.0;
    }

    /**
     * Estimated 95th percentile latency.
     * Walk the buckets from fast to slow until 95% of all requests are covered;
     * the upper bound of that bucket is our p95. Good enough for a dashboard,
     * and needs no raw data.
     */
    public long p95LatencyMs() {
        long total = latencyBuckets.values().stream().mapToLong(Long::longValue).sum();
        if (total == 0) {
            return 0;
        }
        long target = (long) Math.ceil(total * 0.95);
        long seen = 0;
        for (long bound : RouteMetricMinute.LATENCY_BUCKETS_MS) {
            seen += latencyBuckets.getOrDefault("le_" + bound, 0L);
            if (seen >= target) {
                return Math.min(bound, maxLatencyMs);
            }
        }
        return maxLatencyMs;   // falls into the "slower than 10s" bucket
    }
}
