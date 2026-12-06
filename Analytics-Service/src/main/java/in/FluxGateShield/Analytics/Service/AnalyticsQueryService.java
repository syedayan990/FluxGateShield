package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.DTOs.ResponseDto.OverviewResponse;
import in.FluxGateShield.Analytics.DTOs.ResponseDto.RouteStatsResponse;
import in.FluxGateShield.Analytics.DTOs.ResponseDto.TimeSeriesPoint;
import in.FluxGateShield.Analytics.DTOs.ResponseDto.TimeSeriesResponse;
import in.FluxGateShield.Analytics.Document.RequestLog;
import in.FluxGateShield.Analytics.Document.RouteMetricMinute;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Answers the dashboard questions by reading MongoDB.
 * <p>
 * Charts and KPIs read the small pre-aggregated minute documents
 * (route_metrics_minute). Only the "recent requests" table reads raw request_logs.
 * Grouping is done in Java with simple loops so it is easy to follow; for very
 * large installations it can be moved into a MongoDB aggregation pipeline later.
 */
@Service
public class AnalyticsQueryService {

    private static final int MAX_LOGS = 200;

    private final MongoTemplate mongoTemplate;

    public AnalyticsQueryService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    // ------------------------------------------------------------------ KPI cards

    public OverviewResponse overview(Long organizationId, TimeRange range) {
        List<RouteMetricMinute> minutes = loadMinutes(organizationId, null, range);

        MetricTotals totals = new MetricTotals();
        Set<String> routes = new HashSet<>();
        for (RouteMetricMinute minute : minutes) {
            totals.add(minute);
            routes.add(minute.getOrganizationId() + ":" + minute.getRouteId());
        }

        double perMinute = range.minutes() == 0 ? 0
                : Math.round(totals.getTotalRequests() * 100.0 / range.minutes()) / 100.0;

        return new OverviewResponse(
                organizationId, range.from(), range.to(),
                totals.getTotalRequests(),
                totals.getSuccessCount(),
                totals.getClientErrorCount(),
                totals.getServerErrorCount(),
                totals.getRateLimitedCount(),
                totals.getIdempotentReplayCount(),
                totals.errorRatePercent(),
                perMinute,
                totals.avgLatencyMs(),
                totals.p95LatencyMs(),
                totals.getMaxLatencyMs(),
                routes.size());
    }

    // ------------------------------------------------------------------ chart

    public TimeSeriesResponse timeSeries(Long organizationId, String routeId, TimeRange range) {
        int bucketMinutes = range.suggestedBucketMinutes();

        // 1. start with an empty (zero) point for every bucket, so the chart has no gaps
        Map<Long, MetricTotals> buckets = new TreeMap<>();
        long firstBucket = bucketStart(range.from(), bucketMinutes);
        long lastBucket = bucketStart(range.to().minusSeconds(1), bucketMinutes);
        for (long bucket = firstBucket; bucket <= lastBucket; bucket += bucketMinutes) {
            buckets.put(bucket, new MetricTotals());
        }

        // 2. add every minute-document into its bucket
        for (RouteMetricMinute minute : loadMinutes(organizationId, routeId, range)) {
            buckets.computeIfAbsent(bucketStart(minute.getMinute(), bucketMinutes), key -> new MetricTotals())
                    .add(minute);
        }

        // 3. convert to response points
        List<TimeSeriesPoint> points = new ArrayList<>();
        buckets.forEach((bucketMinute, totals) -> points.add(new TimeSeriesPoint(
                Instant.ofEpochSecond(bucketMinute * 60),
                totals.getTotalRequests(),
                totals.getClientErrorCount(),
                totals.getServerErrorCount(),
                totals.getRateLimitedCount(),
                totals.avgLatencyMs())));

        return new TimeSeriesResponse(organizationId, routeId, bucketMinutes, points);
    }

    // ------------------------------------------------------------------ routes table

    public List<RouteStatsResponse> routeStats(Long organizationId, TimeRange range) {
        Map<String, MetricTotals> perRoute = new LinkedHashMap<>();
        Map<String, RouteMetricMinute> sample = new LinkedHashMap<>();

        for (RouteMetricMinute minute : loadMinutes(organizationId, null, range)) {
            String key = minute.getOrganizationId() + ":" + minute.getRouteId();
            perRoute.computeIfAbsent(key, k -> new MetricTotals()).add(minute);
            sample.putIfAbsent(key, minute);
        }

        List<RouteStatsResponse> result = new ArrayList<>();
        perRoute.forEach((key, totals) -> {
            RouteMetricMinute first = sample.get(key);
            result.add(new RouteStatsResponse(
                    first.getOrganizationId(),
                    first.getRouteId(),
                    totals.getTotalRequests(),
                    totals.getSuccessCount(),
                    totals.getClientErrorCount(),
                    totals.getServerErrorCount(),
                    totals.getRateLimitedCount(),
                    totals.errorRatePercent(),
                    totals.avgLatencyMs(),
                    totals.p95LatencyMs(),
                    totals.getMaxLatencyMs()));
        });

        result.sort(Comparator.comparingLong(RouteStatsResponse::requests).reversed());
        return result;
    }

    // ------------------------------------------------------------------ raw logs

    public List<RequestLog> recentLogs(Long organizationId, TimeRange range, String correlationId,
                                       String routeId, String outcome, Integer limit) {
        Criteria criteria = Criteria.where("timestamp").gte(range.from()).lt(range.to());
        if (organizationId != null) {
            criteria = criteria.and("organizationId").is(organizationId);
        }
        if (hasText(correlationId)) {
            criteria = criteria.and("correlationId").is(correlationId.trim());
        }
        if (hasText(routeId)) {
            criteria = criteria.and("routeId").is(routeId.trim());
        }
        if (hasText(outcome)) {
            criteria = criteria.and("outcome").is(outcome.trim().toUpperCase());
        }

        int size = limit == null ? 50 : Math.max(1, Math.min(limit, MAX_LOGS));
        Query query = Query.query(criteria)
                .with(Sort.by(Sort.Direction.DESC, "timestamp"))
                .limit(size);
        return mongoTemplate.find(query, RequestLog.class);
    }

    // ------------------------------------------------------------------ helpers

    private List<RouteMetricMinute> loadMinutes(Long organizationId, String routeId, TimeRange range) {
        Criteria criteria = Criteria.where("minute").gte(range.from()).lt(range.to());
        if (organizationId != null) {
            criteria = criteria.and("organizationId").is(organizationId);
        }
        if (hasText(routeId)) {
            criteria = criteria.and("routeId").is(routeId.trim());
        }
        return mongoTemplate.find(Query.query(criteria), RouteMetricMinute.class);
    }

    /** Epoch-minute at which the bucket containing this instant starts. */
    private static long bucketStart(Instant instant, int bucketMinutes) {
        long epochMinute = instant.getEpochSecond() / 60;
        return epochMinute - Math.floorMod(epochMinute, bucketMinutes);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
