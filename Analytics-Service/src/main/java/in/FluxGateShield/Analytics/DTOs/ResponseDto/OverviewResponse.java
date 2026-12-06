package in.FluxGateShield.Analytics.DTOs.ResponseDto;

import java.time.Instant;

/** KPI cards at the top of the dashboard. */
public record OverviewResponse(
        Long organizationId,          // null = all organizations (platform admin)
        Instant from,
        Instant to,
        long totalRequests,
        long successCount,
        long clientErrorCount,
        long serverErrorCount,
        long rateLimitedCount,
        long idempotentReplayCount,
        double errorRatePercent,      // 5xx / total * 100
        double requestsPerMinute,
        long avgLatencyMs,
        long p95LatencyMs,            // 95% of requests were faster than this (estimated from buckets)
        long maxLatencyMs,
        int routesWithTraffic) {
}
