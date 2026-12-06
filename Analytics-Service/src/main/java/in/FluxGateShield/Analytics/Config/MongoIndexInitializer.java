package in.FluxGateShield.Analytics.Config;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import in.FluxGateShield.Analytics.Document.RequestLog;
import in.FluxGateShield.Analytics.Document.RouteMetricMinute;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Creates the MongoDB indexes once at startup (creating an existing index is a no-op).
 * <pre>
 * request_logs
 *   { organizationId: 1, timestamp: -1 }  -> "latest requests of tenant X"
 *   { correlationId: 1 }                  -> trace one request
 *   { timestamp: 1 }  TTL                 -> MongoDB deletes logs older than N days by itself
 *
 * route_metrics_minute
 *   { organizationId: 1, minute: 1 }      -> charts for a time range
 *   { minute: 1 }     TTL                 -> delete old counters
 * </pre>
 */
@Slf4j
@Component
public class MongoIndexInitializer implements ApplicationRunner {

    private final MongoTemplate mongoTemplate;
    private final long logRetentionDays;
    private final long metricRetentionDays;

    public MongoIndexInitializer(MongoTemplate mongoTemplate,
                                 @Value("${analytics.retention.request-logs-days:30}") long logRetentionDays,
                                 @Value("${analytics.retention.metrics-days:90}") long metricRetentionDays) {
        this.mongoTemplate = mongoTemplate;
        this.logRetentionDays = logRetentionDays;
        this.metricRetentionDays = metricRetentionDays;
    }

    @Override
    public void run(ApplicationArguments args) {
        MongoCollection<Document> logs = mongoTemplate.getCollection(RequestLog.COLLECTION);
        create(logs, Indexes.compoundIndex(Indexes.ascending("organizationId"), Indexes.descending("timestamp")),
                new IndexOptions().name("org_time"));
        create(logs, Indexes.ascending("correlationId"), new IndexOptions().name("correlation"));
        // NEW: "requests of consumer X" (per-consumer usage)
        create(logs, Indexes.compoundIndex(Indexes.ascending("consumerId"), Indexes.descending("timestamp")),
                new IndexOptions().name("consumer_time").sparse(true));
        create(logs, Indexes.ascending("timestamp"),
                new IndexOptions().name("ttl_timestamp").expireAfter(logRetentionDays, TimeUnit.DAYS));

        MongoCollection<Document> metrics = mongoTemplate.getCollection(RouteMetricMinute.COLLECTION);
        create(metrics, Indexes.compoundIndex(Indexes.ascending("organizationId"), Indexes.ascending("minute")),
                new IndexOptions().name("org_minute"));
        create(metrics, Indexes.ascending("minute"),
                new IndexOptions().name("ttl_minute").expireAfter(metricRetentionDays, TimeUnit.DAYS));

        log.info("MongoDB indexes ready (logs kept {} days, metrics kept {} days)",
                logRetentionDays, metricRetentionDays);
    }

    private void create(MongoCollection<Document> collection, Bson keys, IndexOptions options) {
        try {
            collection.createIndex(keys, options);
        } catch (RuntimeException exception) {
            // Happens e.g. if you change the retention days later: drop the old TTL index once in mongosh.
            log.warn("Index {} on {} not created: {}", options.getName(),
                    collection.getNamespace().getCollectionName(), exception.getMessage());
        }
    }
}
