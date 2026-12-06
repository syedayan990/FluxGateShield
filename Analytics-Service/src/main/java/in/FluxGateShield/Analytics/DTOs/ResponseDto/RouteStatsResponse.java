package in.FluxGateShield.Analytics.DTOs.ResponseDto;

/** One row of the "Routes" table. */
public record RouteStatsResponse(
        Long organizationId,
        String routeId,
        long requests,
        long successCount,
        long clientErrors,
        long serverErrors,
        long rateLimited,
        double errorRatePercent,
        long avgLatencyMs,
        long p95LatencyMs,
        long maxLatencyMs) {
}
