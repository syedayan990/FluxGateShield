package in.FluxGateShield.Analytics;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Analytics Service
 * <pre>
 *   Smart Gateway ──(Kafka: gateway-traffic-events)──► TrafficEventConsumer
 *                                                         │
 *                                     TrafficIngestionService saves into MongoDB:
 *                                        request_logs          (1 doc per request, kept 30 days)
 *                                        route_metrics_minute  (counters per route per minute)
 *                                                         │
 *   Dashboard / Admin ──(JWT from Management)──► AnalyticsController ──► AnalyticsQueryService
 * </pre>
 * (The old code excluded MongoAutoConfiguration because Mongo was not set up yet.
 *  Now MongoDB is configured in application.properties, so the exclusion is removed.)
 */
@SpringBootApplication
public class AnalyticsServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(AnalyticsServiceApplication.class, args);
	}

}
