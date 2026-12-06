package in.FluxGateShield.Analytics.DTOs.ResponseDto;

import java.time.Instant;

/** One point on the traffic chart. */
public record TimeSeriesPoint(
        Instant time,
        long requests,
        long clientErrors,
        long serverErrors,
        long rateLimited,
        long avgLatencyMs) {
}
