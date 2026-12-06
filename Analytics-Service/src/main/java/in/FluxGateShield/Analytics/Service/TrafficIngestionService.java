package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Document.RequestLog;
import in.FluxGateShield.Analytics.Document.RouteMetricMinute;
import in.FluxGateShield.Analytics.Event.TrafficEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Writes one TrafficEvent into MongoDB:
 * <ol>
 *   <li>insert the raw request log (skipped if we already stored this eventId)</li>
 *   <li>"+1" on the counters of that route for that minute (upsert)</li>
 * </ol>
 */
@Slf4j
@Service
public class TrafficIngestionService {

    /** Used as routeId when the gateway found no route (only for platform-wide numbers). */
    public static final String UNMATCHED_ROUTE = "_unmatched";

    private final MongoTemplate mongoTemplate;

    public TrafficIngestionService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** @return false if the event was a duplicate and was ignored */
    public boolean ingest(TrafficEvent event) {
        Instant timestamp = event.getTimestamp() == null ? Instant.now() : event.getTimestamp();

        // ---- 1. raw log (dedupe on eventId) ----
        // AUD-10: the log is stored with metricsApplied=false and flagged true after the counters were applied, so a
        // retry after a failed upsert can still apply them ONCE (before: the retry hit DuplicateKey -> undercount).
        RequestLog requestLog = toLog(event, timestamp);
        requestLog.setMetricsApplied(event.getOrganizationId() == null);   // no tenant -> no counters to apply
        try {
            mongoTemplate.insert(requestLog);
        } catch (DuplicateKeyException duplicate) {
            RequestLog existing = mongoTemplate.findById(event.getEventId(), RequestLog.class);
            // null flag = document written before AUD-10 -> treat as applied (never count twice)
            if (existing == null || !Boolean.FALSE.equals(existing.getMetricsApplied())) {
                log.debug("Duplicate traffic event {} ignored", event.getEventId());
                return false;
            }
            log.info("Traffic event {} was stored before but its counters were not applied - applying them now",
                    event.getEventId());
        }

        // ---- 2. per-minute counters (only for requests that belong to a tenant) ----
        if (event.getOrganizationId() != null) {
            incrementMinuteMetrics(event, timestamp);
            mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(event.getEventId())),
                    Update.update("metricsApplied", true), RequestLog.class);
        }
        return true;
    }

    private void incrementMinuteMetrics(TrafficEvent event, Instant timestamp) {
        Instant minute = timestamp.truncatedTo(ChronoUnit.MINUTES);
        String routeId = event.getRouteId() == null ? UNMATCHED_ROUTE : event.getRouteId();
        String id = event.getOrganizationId() + ":" + routeId + ":" + minute.getEpochSecond() / 60;

        int status = event.getStatusCode();
        long latency = Math.max(event.getLatencyMs(), 0);

        Update update = new Update()
                // fields written only when the minute-document is created
                .setOnInsert("organizationId", event.getOrganizationId())
                .setOnInsert("routeId", routeId)
                .setOnInsert("minute", minute)
                // counters
                .inc("totalRequests", 1L)
                .inc("successCount", status < 400 ? 1L : 0L)
                .inc("clientErrorCount", status >= 400 && status < 500 ? 1L : 0L)
                .inc("serverErrorCount", status >= 500 ? 1L : 0L)
                .inc("rateLimitedCount", event.isRateLimited() ? 1L : 0L)
                .inc("idempotentReplayCount", event.isIdempotentReplay() ? 1L : 0L)
                .inc("totalLatencyMs", latency)
                .inc("latencyBuckets." + RouteMetricMinute.bucketFor(latency), 1L)
                .max("maxLatencyMs", latency);

        // 1L (not 1): stored as 64-bit numbers in MongoDB, matching the Java long fields.
        // upsert = update the document if it exists, otherwise create it. Atomic in MongoDB.
        mongoTemplate.upsert(Query.query(Criteria.where("_id").is(id)), update, RouteMetricMinute.class);
    }

    private RequestLog toLog(TrafficEvent event, Instant timestamp) {
        RequestLog requestLog = new RequestLog();
        requestLog.setId(event.getEventId());
        requestLog.setCorrelationId(event.getCorrelationId());
        requestLog.setOrganizationId(event.getOrganizationId());
        requestLog.setRouteId(event.getRouteId());
        requestLog.setMethod(event.getMethod());
        requestLog.setPath(event.getPath());
        requestLog.setStatusCode(event.getStatusCode());
        requestLog.setOutcome(event.getOutcome());
        requestLog.setLatencyMs(event.getLatencyMs());
        requestLog.setRateLimited(event.isRateLimited());
        requestLog.setIdempotentReplay(event.isIdempotentReplay());
        requestLog.setClientIp(event.getClientIp());
        requestLog.setTimestamp(timestamp);
        requestLog.setConsumerId(event.getConsumerId());
        requestLog.setConsumerName(event.getConsumerName());
        requestLog.setTraceId(event.getTraceId());
        return requestLog;
    }
}
