package in.FluxGateShield.Analytics.DTOs.ResponseDto;

import java.util.List;

/** Chart data. bucketMinutes = how many minutes one point represents (1, 5, 15, 60...). */
public record TimeSeriesResponse(
        Long organizationId,
        String routeId,
        int bucketMinutes,
        List<TimeSeriesPoint> points) {
}
