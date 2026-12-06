package in.FluxGateShield.Analytics.Controller;

import in.FluxGateShield.Analytics.DTOs.ResponseDto.OverviewResponse;
import in.FluxGateShield.Analytics.DTOs.ResponseDto.RouteStatsResponse;
import in.FluxGateShield.Analytics.DTOs.ResponseDto.TimeSeriesResponse;
import in.FluxGateShield.Analytics.Document.RequestLog;
import in.FluxGateShield.Analytics.Service.AnalyticsQueryService;
import in.FluxGateShield.Analytics.Service.AnalyticsScopeService;
import in.FluxGateShield.Analytics.Service.TimeRange;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only analytics API. All endpoints need a JWT from the Management Service.
 * <pre>
 *   GET /api/analytics/overview?range=24h
 *   GET /api/analytics/timeseries?range=24h&routeId=orders-v1
 *   GET /api/analytics/routes?range=7d
 *   GET /api/analytics/logs?range=1h&correlationId=...&routeId=...&outcome=RATE_LIMITED&limit=50
 * </pre>
 * organizationId is only used for PLATFORM_ADMIN; tenants always get their own data.
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsQueryService queryService;
    private final AnalyticsScopeService scopeService;

    public AnalyticsController(AnalyticsQueryService queryService, AnalyticsScopeService scopeService) {
        this.queryService = queryService;
        this.scopeService = scopeService;
    }

    @GetMapping("/overview")
    public ResponseEntity<OverviewResponse> overview(
            @RequestParam(defaultValue = "24h") String range,
            @RequestParam(required = false) Long organizationId) {
        Long scope = scopeService.resolveOrganization(organizationId);
        return ResponseEntity.ok(queryService.overview(scope, TimeRange.lastPeriod(range)));
    }

    @GetMapping("/timeseries")
    public ResponseEntity<TimeSeriesResponse> timeSeries(
            @RequestParam(defaultValue = "24h") String range,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) Long organizationId) {
        Long scope = scopeService.resolveOrganization(organizationId);
        return ResponseEntity.ok(queryService.timeSeries(scope, routeId, TimeRange.lastPeriod(range)));
    }

    @GetMapping("/routes")
    public ResponseEntity<List<RouteStatsResponse>> routes(
            @RequestParam(defaultValue = "24h") String range,
            @RequestParam(required = false) Long organizationId) {
        Long scope = scopeService.resolveOrganization(organizationId);
        return ResponseEntity.ok(queryService.routeStats(scope, TimeRange.lastPeriod(range)));
    }

    @GetMapping("/logs")
    public ResponseEntity<List<RequestLog>> logs(
            @RequestParam(defaultValue = "1h") String range,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Long organizationId) {
        Long scope = scopeService.resolveOrganization(organizationId);
        return ResponseEntity.ok(queryService.recentLogs(scope, TimeRange.lastPeriod(range),
                correlationId, routeId, outcome, limit));
    }
}
